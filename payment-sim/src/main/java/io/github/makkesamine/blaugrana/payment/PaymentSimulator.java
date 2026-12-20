package io.github.makkesamine.blaugrana.payment;

import io.github.makkesamine.blaugrana.common.WebhookSignature;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

/**
 * A fake payment provider: it answers 202, waits a random time, then calls back with a signed result.
 * It can fail, be slow, never answer, or send the same event twice, to exercise every path of the shop.
 */
public class PaymentSimulator {

    private static final Logger log = LoggerFactory.getLogger(PaymentSimulator.class);

    public enum Scenario { AUTO, SUCCESS, FAIL, SLOW, DUPLICATE, SILENT }

    public record PaymentRequest(String paymentRef, UUID orderId, int amountCents, Scenario scenario) {}

    private final SimProperties props;
    private final WebClient client = WebClient.create();
    private final Map<String, String> payments = new ConcurrentHashMap<>(); // paymentRef -> status
    private final Map<String, Boolean> refunds = new ConcurrentHashMap<>();

    public PaymentSimulator(SimProperties props) {
        this.props = props;
    }

    /** @return false if this payment reference was already accepted (a retry of the same request). */
    public boolean accept(PaymentRequest req) {
        if (payments.putIfAbsent(req.paymentRef(), "PENDING") != null) return false;
        Scenario scenario = props.scenariosEnabled() && req.scenario() != null ? req.scenario() : Scenario.AUTO;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        boolean fail = scenario == Scenario.FAIL || (scenario == Scenario.AUTO && rnd.nextDouble() < props.failureRate());
        boolean duplicate = scenario == Scenario.DUPLICATE || (scenario == Scenario.AUTO && rnd.nextDouble() < props.duplicateRate());
        long delay = scenario == Scenario.SLOW ? 8000
                : props.minDelayMs() + (long) (rnd.nextDouble() * Math.max(0, props.maxDelayMs() - props.minDelayMs()));
        String status = fail ? "FAILED" : "SUCCEEDED";
        String body = "{\"eventId\":\"evt_" + UUID.randomUUID() + "\",\"paymentRef\":\"" + req.paymentRef() + "\",\"orderId\":\""
                + req.orderId() + "\",\"amountCents\":" + req.amountCents() + ",\"status\":\"" + status + "\"}";
        if (scenario != Scenario.SILENT) {
            Mono<Void> send = send(body).then(duplicate ? send(body) : Mono.empty());
            Mono.delay(Duration.ofMillis(delay)).then(send).doOnSuccess(v -> payments.put(req.paymentRef(), status))
                    .onErrorResume(e -> {
                        log.warn("webhook for {} could not be delivered: {}", req.paymentRef(), e.toString());
                        return Mono.empty();
                    }).subscribe();
        }
        return true;
    }

    private Mono<Void> send(String body) {
        // the signature is made at each attempt, so a retry is never "too old"
        return Mono.defer(() -> client.post().uri(props.webhookUrl())
                        .header("X-Signature", WebhookSignature.sign(props.webhookSecret(), Instant.now(), body))
                        .header("Content-Type", "application/json").bodyValue(body)
                        .retrieve().toBodilessEntity().then())
                .retryWhen(Retry.backoff(3, Duration.ofMillis(500)));
    }

    /** Idempotent: refunding twice is one refund. */
    public boolean refund(String paymentRef) {
        return refunds.putIfAbsent(paymentRef, true) == null;
    }
}
