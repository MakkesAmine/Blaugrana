package io.github.makkesamine.blaugrana.booking.outbox;

import io.github.makkesamine.blaugrana.common.OrderEvent;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Publishes the outbox rows to Kafka. The rows are written in the order's transaction, so no event is lost
 * if Kafka is down: they wait here. A row is marked published only after Kafka acknowledged it; if the
 * process dies in between, the row is sent again, so consumers must ignore an event they already saw
 * (the event id is the outbox id, stable across the retry). Several relays can run at once: rows are
 * locked with SKIP LOCKED.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final KafkaTemplate<String, String> kafka;
    private Disposable subscription;

    public OutboxRelay(DatabaseClient db, TransactionalOperator tx, KafkaTemplate<String, String> kafka) {
        this.db = db;
        this.tx = tx;
        this.kafka = kafka;
    }

    public void start(Duration interval) {
        subscription = Flux.interval(interval, Schedulers.parallel()).onBackpressureDrop()
                .concatMap(t -> publishBatch().onErrorResume(e -> {
                    log.warn("outbox relay: {} (the rows stay in the outbox and are retried)", e.toString());
                    return Mono.empty();
                })).subscribe();
    }

    public void stop() {
        if (subscription != null) subscription.dispose();
    }

    /** @return how many rows were published in this batch. */
    public Mono<Integer> publishBatch() {
        Mono<Integer> work = db.sql("SELECT id, type, aggregate_id, payload::text AS payload FROM outbox"
                        + " WHERE published_at IS NULL ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED")
                .map(r -> new Object[] {r.get("id", Long.class), r.get("type", String.class), r.get("aggregate_id", String.class), r.get("payload", String.class)})
                .all().concatMap(row -> send(row).then(db.sql("UPDATE outbox SET published_at = now() WHERE id = :i").bind("i", row[0]).fetch().rowsUpdated()))
                .count().map(Long::intValue);
        return tx.transactional(work);
    }

    private Mono<Void> send(Object[] row) {
        OrderEvent e = OrderEvent.fromJson((String) row[3]);
        String json = new OrderEvent((Long) row[0], e.type(), e.orderId(), e.matchId(), e.userId(), e.seatIds(), e.totalCents()).toJson();
        return Mono.fromCallable(() -> kafka.send((String) row[1], (String) row[2], json).get(10, TimeUnit.SECONDS))
                .subscribeOn(Schedulers.boundedElastic()).then();
    }
}
