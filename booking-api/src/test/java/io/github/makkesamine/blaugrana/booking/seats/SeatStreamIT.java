package io.github.makkesamine.blaugrana.booking.seats;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.FullInfraSupport;
import io.github.makkesamine.blaugrana.booking.TestApi;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "blaugrana.seats.heartbeat=PT1S")
@AutoConfigureWebTestClient
class SeatStreamIT extends FullInfraSupport {

    static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort int port;
    @Autowired WebTestClient client;
    @Autowired ReactiveStringRedisTemplate redis;

    String base() { return "http://127.0.0.1:" + port; }
    TestApi api() { return new TestApi(client, WEBHOOK_SECRET); }

    private static int stateOf(byte[] state, int seat) {
        return (state[(seat * 2) / 8] >> (6 - (seat * 2) % 8)) & 3; // Redis writes the first seat in the two high bits
    }

    private byte[] snapshot(long match) {
        return client.get().uri("/api/matches/{m}/seats/snapshot", match).exchange().expectStatus().isOk().expectBody(byte[].class).returnResult().getResponseBody();
    }

    /** What a browser holds: the snapshot, then every change applied in order. */
    private Map<Integer, Integer> replay(SseClient c) {
        Map<Integer, Integer> state = new HashMap<>();
        for (var e : c.events) {
            if ("snapshot".equals(e.event())) {
                state.clear();
                JsonNode n = JSON.readTree(e.data());
                byte[] raw = Base64.getDecoder().decode(n.get("state").asString());
                for (int s = 0; s < n.get("seats").asInt() + 1; s++) if (stateOf(raw, s) != 0) state.put(s, stateOf(raw, s));
            } else if ("delta".equals(e.event())) {
                JsonNode n = JSON.readTree(e.data());
                if (n.get("v").asInt() == 0) state.remove(n.get("s").asInt()); else state.put(n.get("s").asInt(), n.get("v").asInt());
            }
        }
        return state;
    }

    private Map<Integer, Integer> serverState(long match) {
        byte[] raw = snapshot(match);
        Map<Integer, Integer> state = new HashMap<>();
        for (int s = 0; s <= 104_123; s++) if (stateOf(raw, s) != 0) state.put(s, stateOf(raw, s));
        return state;
    }

    @Test
    void theSnapshotShowsHeldSeatsAndStaysUnderThirtyKilobytesGzipped() throws Exception {
        var alice = api().register();
        api().holdId(alice, 20, 7, 8);
        byte[] raw = snapshot(20);
        assertThat(raw.length).isEqualTo((104_123 * 2 + 8) / 8 + 1);
        assertThat(List.of(stateOf(raw, 6), stateOf(raw, 7), stateOf(raw, 8), stateOf(raw, 9))).containsExactly(0, 1, 1, 0);

        // sparse (the usual case) and worst case (every seat in a random state): transferred sizes with gzip
        long sparse = gzippedSize(20);
        byte[] random = new byte[26_100];
        new Random(42).nextBytes(random);
        redis.getConnectionFactory().getReactiveConnection().stringCommands()
                .set(ByteBuffer.wrap("state:{21}".getBytes()), ByteBuffer.wrap(random)).block();
        long worst = gzippedSize(21);
        System.out.println("SNAPSHOT_BYTES sparse=" + sparse + " worst_case=" + worst);
        assertThat(sparse).isLessThan(2_000);
        assertThat(worst).isLessThan(30_000);
    }

    private long gzippedSize(long match) throws Exception {
        HttpResponse<byte[]> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(base() + "/api/matches/" + match + "/seats/snapshot"))
                .header("Accept-Encoding", "gzip").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(r.headers().firstValue("Content-Encoding")).contains("gzip");
        return r.body().length;
    }

    @Test
    void aBrowserSeesChangesLiveAndTheSequenceNumbersOnlyGrow() throws Exception {
        try (SseClient c = new SseClient(base(), 22, null)) {
            c.await(() -> !c.ofType("snapshot").isEmpty(), Duration.ofSeconds(5));
            var alice = api().register();
            String hold = api().holdId(alice, 22, 31, 32);
            c.await(() -> c.ofType("delta").size() >= 2, Duration.ofSeconds(5));
            assertThat(replay(c)).containsEntry(31, 1).containsEntry(32, 1);
            client.delete().uri("/api/matches/22/holds/{h}", hold).header("Authorization", "Bearer " + alice.token()).exchange().expectStatus().isNoContent();
            c.await(() -> c.ofType("delta").size() >= 4, Duration.ofSeconds(5));
            assertThat(replay(c)).doesNotContainKeys(31, 32);
            List<StreamId> ids = c.ofType("delta").stream().map(e -> StreamId.parse(e.id())).toList();
            assertThat(ids).isSorted().doesNotHaveDuplicates();
        }
    }

    /** A browser loses its connection for 30 seconds while seats keep changing: when it comes back it has the exact state. */
    @Test
    void afterThirtySecondsOfflineTheBrowserFindsTheExactState() throws Exception {
        var alice = api().register();
        String lastId;
        SseClient first = new SseClient(base(), 23, null);
        try {
            first.await(() -> !first.ofType("snapshot").isEmpty(), Duration.ofSeconds(5));
            api().holdId(alice, 23, 41);
            first.await(() -> !first.ofType("delta").isEmpty(), Duration.ofSeconds(5));
            lastId = first.lastId();
        } finally {
            first.close(); // connection lost
        }
        // while it is away: a new buyer every second takes seats, one hold is released, one order is paid
        long end = System.currentTimeMillis() + 30_000;
        int seat = 50;
        while (System.currentTimeMillis() < end) {
            var u = api().register();
            api().holdId(u, 23, seat++);
            if (seat % 3 == 0) api().holdId(alice, 23, 41, 42); // Alice changes her mind: the hold is replaced
            Thread.sleep(1000);
        }
        // the old events it saw + what comes after the reconnection
        try (SseClient again = new SseClient(base(), 23, lastId)) {
            again.await(() -> again.events.stream().anyMatch(e -> "delta".equals(e.event())), Duration.ofSeconds(5));
            Thread.sleep(1500);
            assertThat(again.ofType("snapshot")).as("no snapshot needed: the missed changes are replayed").isEmpty();
            Map<Integer, Integer> rebuilt = new HashMap<>(replay(first));
            for (var e : again.ofType("delta")) {
                JsonNode n = JSON.readTree(e.data());
                if (n.get("v").asInt() == 0) rebuilt.remove(n.get("s").asInt()); else rebuilt.put(n.get("s").asInt(), n.get("v").asInt());
            }
            assertThat(rebuilt).isEqualTo(serverState(23));
        }
    }

    @Test
    void aBrowserTooFarBehindIsGivenAFreshSnapshot() throws Exception {
        // 95,000 changes in the stream: it is about to be trimmed, so an old position cannot be trusted
        redis.execute(new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                "for i = 1, 95000 do redis.call('XADD', KEYS[1], '*', 'seat', 1, 'state', 1, 'hold', 'x') end return 1", Long.class),
                List.of("deltas:{24}"), List.of()).blockLast();
        try (SseClient c = new SseClient(base(), 24, "1-0")) {
            c.await(() -> !c.events.isEmpty(), Duration.ofSeconds(8));
            assertThat(c.events.get(0).event()).isEqualTo("snapshot");
        }
    }

    @Test
    void theStreamSendsHeartbeatsSoIdleConnectionsStayOpen() throws Exception {
        try (SseClient c = new SseClient(base(), 25, null)) {
            c.await(() -> c.events.stream().anyMatch(e -> e.comment() != null), Duration.ofSeconds(5));
        }
    }
}
