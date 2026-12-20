package io.github.makkesamine.blaugrana.booking.seats;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.Disposable;

/** A browser stand-in: opens the event stream, keeps every event it receives. */
final class SseClient implements AutoCloseable {

    final List<ServerSentEvent<String>> events = new CopyOnWriteArrayList<>();
    private final Disposable subscription;

    SseClient(String baseUrl, long match, String lastEventId) {
        WebClient.RequestHeadersSpec<?> req = WebClient.create(baseUrl).get().uri("/api/matches/{m}/seats/stream", match).accept(MediaType.TEXT_EVENT_STREAM);
        if (lastEventId != null) req = req.header("Last-Event-ID", lastEventId);
        subscription = req.retrieve().bodyToFlux(new ParameterizedTypeReference<ServerSentEvent<String>>() {}).subscribe(events::add, e -> { });
    }

    List<ServerSentEvent<String>> ofType(String type) {
        return events.stream().filter(e -> type.equals(e.event())).toList();
    }

    void await(java.util.function.BooleanSupplier condition, Duration timeout) throws InterruptedException {
        long end = System.currentTimeMillis() + timeout.toMillis();
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(25);
        if (!condition.getAsBoolean()) throw new AssertionError("condition not met within " + timeout + "; events so far: " + events.size());
    }

    String lastId() {
        for (int i = events.size() - 1; i >= 0; i--) if (events.get(i).id() != null) return events.get(i).id();
        return null;
    }

    @Override
    public void close() {
        subscription.dispose();
    }
}
