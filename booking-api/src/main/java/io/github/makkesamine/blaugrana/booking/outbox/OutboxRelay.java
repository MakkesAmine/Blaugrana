package io.github.makkesamine.blaugrana.booking.outbox;

import io.github.makkesamine.blaugrana.common.OrderEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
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
    private static final int BATCH = 200;

    private record Row(long id, String type, String aggregateId, String payload) {}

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
                // a full batch means there is more: go on at once instead of waiting for the next tick
                .concatMap(t -> publishBatch().expand(n -> n == BATCH ? publishBatch() : Mono.empty()).then().onErrorResume(e -> {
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
                        + " WHERE published_at IS NULL ORDER BY id LIMIT " + BATCH + " FOR UPDATE SKIP LOCKED")
                .map(r -> new Row(r.get("id", Long.class), r.get("type", String.class), r.get("aggregate_id", String.class), r.get("payload", String.class)))
                .all().collectList()
                .flatMap(rows -> rows.isEmpty() ? Mono.just(0) : send(rows)
                        // the ids are numbers read from the database just above
                        .then(db.sql("UPDATE outbox SET published_at = now() WHERE id IN ("
                                + rows.stream().map(row -> Long.toString(row.id())).collect(Collectors.joining(",")) + ")").fetch().rowsUpdated())
                        .thenReturn(rows.size()));
        return tx.transactional(work);
    }

    /**
     * The whole batch is in flight at once: waiting for each acknowledgement in turn made QR codes wait for half a
     * minute behind a big sale. The idempotent producer keeps the order of the sends within a partition, and if one
     * fails the transaction is rolled back, so every row is sent again (consumers ignore what they already handled).
     */
    private Mono<Void> send(List<Row> rows) {
        return Mono.fromCallable(() -> {
            List<CompletableFuture<?>> sent = new ArrayList<>(rows.size());
            for (Row row : rows) {
                OrderEvent e = OrderEvent.fromJson(row.payload());
                String json = new OrderEvent(row.id(), e.type(), e.orderId(), e.matchId(), e.userId(), e.seatIds(), e.totalCents()).toJson();
                sent.add(kafka.send(row.type(), row.aggregateId(), json));
            }
            CompletableFuture.allOf(sent.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
            return sent.size();
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }
}
