package io.github.makkesamine.blaugrana.booking.payment;

import java.util.UUID;
import reactor.core.publisher.Mono;

/** The (simulated) payment provider. The result comes back later as a signed webhook. */
public interface PaymentGateway {

    Mono<Void> requestPayment(String paymentRef, UUID orderId, int amountCents);

    Mono<Void> refund(String paymentRef);
}
