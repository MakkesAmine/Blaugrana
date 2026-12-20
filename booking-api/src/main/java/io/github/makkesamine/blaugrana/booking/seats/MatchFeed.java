package io.github.makkesamine.blaugrana.booking.seats;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/**
 * One reader per match for all the browsers: it reads the Redis stream every few milliseconds and keeps the
 * latest changes in memory. A browser then reads from this memory, not from Redis, so 5,000 watchers cost
 * one Redis read per tick, not 5,000.
 */
public class MatchFeed {

    public record Change(StreamId id, int seat, int state) {}

    /** Thrown to a reader that fell so far behind that the changes it needs are gone: it must start from a snapshot. */
    public static class Resync extends RuntimeException {
        public Resync() { super("resync needed", null, false, false); }
    }

    private final int capacity;
    private final List<Change> buffer = new ArrayList<>();
    private final Sinks.Many<Long> ticks = Sinks.many().multicast().directBestEffort();
    private StreamId startId;                 // the stream position when this feed began
    private StreamId evictedUpTo = StreamId.ZERO;
    private long tick;
    final AtomicInteger readers = new AtomicInteger();
    volatile long idleSince = System.currentTimeMillis();

    public MatchFeed(StreamId startId, int capacity) {
        this.startId = startId;
        this.capacity = capacity;
    }

    public synchronized StreamId lastId() {
        return buffer.isEmpty() ? startId : buffer.get(buffer.size() - 1).id();
    }

    public synchronized StreamId startId() {
        return startId;
    }

    public synchronized void append(List<Change> changes) {
        if (changes.isEmpty()) return;
        buffer.addAll(changes);
        while (buffer.size() > capacity) {
            evictedUpTo = buffer.remove(0).id();
        }
        ticks.tryEmitNext(++tick);
    }

    /** The changes after {@code cursor}, in order. */
    public synchronized List<Change> after(StreamId cursor) {
        if (cursor.compareTo(evictedUpTo) < 0) throw new Resync();
        // buffers are small and sorted: a binary search finds the first change after the cursor
        int lo = 0, hi = buffer.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (buffer.get(mid).id().compareTo(cursor) <= 0) lo = mid + 1; else hi = mid;
        }
        return new ArrayList<>(buffer.subList(lo, buffer.size()));
    }

    /** Emits each time new changes arrive. */
    public Flux<Long> ticks() {
        return ticks.asFlux();
    }
}
