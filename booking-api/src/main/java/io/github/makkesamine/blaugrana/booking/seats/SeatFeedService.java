package io.github.makkesamine.blaugrana.booking.seats;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Seat availability for the browsers: a compact snapshot, then a live stream of changes that a browser can
 * resume after a disconnection. Sequence numbers are the Redis stream ids.
 */
public class SeatFeedService {

    private static final Logger log = LoggerFactory.getLogger(SeatFeedService.class);
    static final Duration POLL = Duration.ofMillis(40);
    static final int BUFFER = 20_000;
    /** The stream keeps about 100,000 entries (see the Lua scripts); this near the limit, older changes are gone. */
    static final int TRIMMED_AT = 90_000;

    public record Snapshot(StreamId seq, byte[] state) {}

    private final ReactiveStringRedisTemplate redis;
    private final int seatCount;
    private final Map<Long, MatchFeed> feeds = new ConcurrentHashMap<>();
    private final Map<Long, Disposable> pollers = new ConcurrentHashMap<>();
    private final Duration heartbeat;

    public SeatFeedService(ReactiveStringRedisTemplate redis, int seatCount, Duration heartbeat) {
        this.redis = redis;
        this.seatCount = seatCount;
        this.heartbeat = heartbeat;
        Flux.interval(Duration.ofSeconds(10)).subscribe(t -> closeIdleFeeds());
    }

    static String stateKey(long m) { return "state:{" + m + "}"; }
    static String deltasKey(long m) { return "deltas:{" + m + "}"; }

    public int seatCount() {
        return seatCount;
    }

    /** The state of every seat (2 bits each: 0 free, 1 held, 2 sold, 3 blocked) and the stream position it is current at. */
    public Mono<Snapshot> snapshot(long match) {
        // The position is read first: replaying the changes after it on top of a state that already contains some
        // of them is harmless, because every change carries the seat's new state, not an increment.
        return lastStreamId(match).flatMap(seq -> redis.getConnectionFactory().getReactiveConnection().stringCommands()
                .get(ByteBuffer.wrap(stateKey(match).getBytes())).map(buf -> {
                    byte[] raw = new byte[buf.remaining()];
                    buf.get(raw);
                    return raw;
                }).defaultIfEmpty(new byte[0]).map(raw -> new Snapshot(seq, pad(raw))));
    }

    private byte[] pad(byte[] raw) {
        byte[] full = new byte[(seatCount * 2 + 8) / 8 + 1];
        System.arraycopy(raw, 0, full, 0, Math.min(raw.length, full.length));
        return full;
    }

    private Mono<StreamId> lastStreamId(long match) {
        return redis.opsForStream().reverseRange(deltasKey(match), Range.unbounded(), org.springframework.data.redis.connection.Limit.limit().count(1))
                .next().map(r -> StreamId.parse(r.getId().getValue())).defaultIfEmpty(StreamId.ZERO);
    }

    private final Map<Long, Mono<MatchFeed>> feedMonos = new ConcurrentHashMap<>();

    /** Gets (or starts) the feed of a match. Nothing here blocks: it runs on the web server's event loop. */
    private Mono<MatchFeed> acquire(long match) {
        return feedMonos.computeIfAbsent(match, m -> lastStreamId(m).map(start -> {
            MatchFeed f = new MatchFeed(start, BUFFER);
            feeds.put(m, f);
            pollers.put(m, Flux.interval(POLL, Schedulers.parallel()).onBackpressureDrop()
                    .concatMap(t -> poll(m, f).onErrorResume(e -> {
                        log.warn("seat feed of match {}: {}", m, e.toString());
                        return Mono.empty();
                    })).subscribe());
            return f;
        }).cache()).doOnNext(f -> f.readers.incrementAndGet());
    }

    private void release(MatchFeed feed) {
        if (feed.readers.decrementAndGet() <= 0) feed.idleSince = System.currentTimeMillis();
    }

    private void closeIdleFeeds() {
        feeds.entrySet().removeIf(e -> {
            MatchFeed f = e.getValue();
            if (f.readers.get() <= 0 && System.currentTimeMillis() - f.idleSince > 30_000) {
                Disposable d = pollers.remove(e.getKey());
                if (d != null) d.dispose();
                feedMonos.remove(e.getKey());
                return true;
            }
            return false;
        });
    }

    private Mono<Void> poll(long match, MatchFeed feed) {
        StreamId from = feed.lastId();
        return redis.opsForStream().read(StreamReadOptions.empty().count(1000), StreamOffset.create(deltasKey(match), ReadOffset.from(from.toString())))
                .map(SeatFeedService::toChange).collectList().doOnNext(feed::append).then();
    }

    private static MatchFeed.Change toChange(MapRecord<String, Object, Object> r) {
        return new MatchFeed.Change(StreamId.parse(r.getId().getValue()), Integer.parseInt(r.getValue().get("seat").toString()),
                Integer.parseInt(r.getValue().get("state").toString()));
    }

    /**
     * The server-sent events of a match. Without {@code since} (or when it is too old) it starts with a snapshot;
     * otherwise it replays what the browser missed, then follows live. Each change event carries its sequence
     * number as the SSE id, so the browser's EventSource sends it back as Last-Event-ID when it reconnects.
     */
    public Flux<ServerSentEvent<String>> stream(long match, String since) {
        return Flux.defer(() -> acquire(match).flatMapMany(feed -> {
            AtomicReference<StreamId> cursor = new AtomicReference<>();
            Flux<ServerSentEvent<String>> head = start(match, since, feed, cursor);
            Flux<ServerSentEvent<String>> live = feed.ticks().startWith(0L).onBackpressureLatest().concatMap(t -> {
                List<MatchFeed.Change> news = feed.after(cursor.get());
                if (!news.isEmpty()) cursor.set(news.get(news.size() - 1).id());
                return Flux.fromIterable(news).map(SeatFeedService::event);
            }, 1);
            Flux<ServerSentEvent<String>> beats = Flux.interval(heartbeat).map(i -> ServerSentEvent.<String>builder().comment("heartbeat").build());
            return head.concatWith(Flux.defer(() -> live)).mergeWith(beats)
                    .onErrorResume(MatchFeed.Resync.class, e -> stream(match, null))
                    .doFinally(sig -> release(feed));
        }));
    }

    private Flux<ServerSentEvent<String>> start(long match, String since, MatchFeed feed, AtomicReference<StreamId> cursor) {
        Mono<Boolean> needSnapshot = since == null || since.isBlank() ? Mono.just(true) : trimmed(match, StreamId.parse(since));
        return needSnapshot.flatMapMany(snap -> {
            if (snap) {
                return snapshot(match).flatMapMany(s -> {
                    cursor.set(s.seq().compareTo(feed.startId()) < 0 ? feed.startId() : s.seq());
                    return Flux.just(snapshotEvent(s));
                });
            }
            StreamId from = StreamId.parse(since);
            cursor.set(from);
            // what happened between the browser's position and the point where this feed's memory begins
            if (from.compareTo(feed.startId()) >= 0) return Flux.empty();
            return redis.opsForStream().range(deltasKey(match), Range.rightUnbounded(Range.Bound.exclusive(from.toString())))
                    .map(SeatFeedService::toChange).filter(c -> c.id().compareTo(feed.startId()) <= 0)
                    .doOnNext(c -> cursor.set(c.id())).map(SeatFeedService::event)
                    .concatWith(Mono.fromRunnable(() -> {
                        if (cursor.get().compareTo(feed.startId()) < 0) cursor.set(feed.startId());
                    }).then(Mono.empty()));
        });
    }

    private Mono<Boolean> trimmed(long match, StreamId since) {
        return redis.opsForStream().size(deltasKey(match)).defaultIfEmpty(0L)
                .flatMap(len -> len < TRIMMED_AT ? Mono.just(false) : redis.opsForStream().range(deltasKey(match), Range.unbounded(),
                                org.springframework.data.redis.connection.Limit.limit().count(1)).next()
                        .map(first -> since.compareTo(StreamId.parse(first.getId().getValue())) < 0).defaultIfEmpty(false));
    }

    private static ServerSentEvent<String> event(MatchFeed.Change c) {
        return ServerSentEvent.<String>builder().id(c.id().toString()).event("delta").data("{\"s\":" + c.seat() + ",\"v\":" + c.state() + "}").build();
    }

    private ServerSentEvent<String> snapshotEvent(Snapshot s) {
        return ServerSentEvent.<String>builder().id(s.seq().toString()).event("snapshot")
                .data("{\"seq\":\"" + s.seq() + "\",\"seats\":" + seatCount + ",\"state\":\"" + Base64.getEncoder().encodeToString(s.state()) + "\"}").build();
    }
}
