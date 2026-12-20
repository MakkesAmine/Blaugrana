package io.github.makkesamine.blaugrana.booking.seats;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.FullInfraSupport;
import io.github.makkesamine.blaugrana.booking.TestApi;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

/**
 * Opens thousands of event streams at once and measures how long a seat change takes to reach all of them.
 * Heavy: run on purpose with  -Dload=true -Dtest=SeatLoadIT.  The clients and the server share one JVM and one
 * machine, so the numbers are indicative, not a production figure.
 */
@EnabledIfSystemProperty(named = "load", matches = "true")
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class SeatLoadIT extends FullInfraSupport {

    @LocalServerPort int port;
    @Autowired WebTestClient client;

    @Test
    void fiveThousandWatchersAllSeeAChange() throws Exception {
        int watchers = Integer.getInteger("watchers", 5000);
        AtomicInteger snapshots = new AtomicInteger();
        AtomicInteger deltas = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<String> firstError = new java.util.concurrent.atomic.AtomicReference<>();
        AtomicLong lastDeltaAt = new AtomicLong();
        CountDownLatch allDeltas = new CountDownLatch(watchers);
        HttpClient http = HttpClient.create(ConnectionProvider.builder("load").maxConnections(watchers + 100).pendingAcquireMaxCount(watchers).build());
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long before = rt.totalMemory() - rt.freeMemory();

        for (int i = 0; i < watchers; i++) {
            // a message can be cut anywhere between two network chunks: keep the last characters of the previous one
            StringBuilder tail = new StringBuilder();
            boolean[] seen = new boolean[2];
            http.get().uri("http://127.0.0.1:" + port + "/api/matches/30/seats/stream").responseContent().asString().subscribe(chunk -> {
                String text = tail + chunk;
                tail.setLength(0);
                tail.append(text, Math.max(0, text.length() - 32), text.length());
                if (!seen[0] && text.contains("event:snapshot")) { seen[0] = true; snapshots.incrementAndGet(); }
                if (!seen[1] && text.contains("\"s\":401")) {
                    seen[1] = true;
                    deltas.incrementAndGet();
                    lastDeltaAt.set(System.nanoTime());
                    allDeltas.countDown();
                }
            }, e -> { errors.incrementAndGet(); firstError.compareAndSet(null, e.toString()); });
            if (i % 100 == 99) Thread.sleep(200); // about 500 new connections per second
        }
        long end = System.currentTimeMillis() + 60_000;
        while (snapshots.get() < watchers && System.currentTimeMillis() < end) Thread.sleep(100);
        System.out.println("LOAD_CONNECTED=" + snapshots.get() + "/" + watchers + " errors=" + errors.get() + " first=" + firstError.get());
        assertThat(snapshots.get()).isEqualTo(watchers);
        System.gc();
        long connected = rt.totalMemory() - rt.freeMemory();

        var user = new TestApi(client, WEBHOOK_SECRET).register();
        long t0 = System.nanoTime();
        new TestApi(client, WEBHOOK_SECRET).holdId(user, 30, 401);
        boolean ok = allDeltas.await(30, TimeUnit.SECONDS);
        long ms = (lastDeltaAt.get() - t0) / 1_000_000;
        System.out.println("LOAD_RESULT watchers=" + watchers + " all_received=" + ok + " fanout_millis=" + ms
                + " heap_added_MB=" + (connected - before) / 1_048_576);
        assertThat(ok).isTrue();
    }
}
