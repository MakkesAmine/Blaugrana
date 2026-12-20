package io.github.makkesamine.blaugrana.booking.payment;

import java.util.UUID;
import reactor.core.publisher.Mono;

/** The (simulated) payment provider. The result comes back later as a signed webhook. */
public interface PaymentGateway {

    /** @param scenario a demo behaviour (SUCCESS, FAIL, SLOW, DUPLICATE, SILENT) or null for the simulator's own dice */
    Mono<Void> requestPayment(String paymentRef, UUID orderId, int amountCents, String scenario);

    Mono<Void> refund(String paymentRef);
}
