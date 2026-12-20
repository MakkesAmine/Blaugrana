package io.github.makkesamine.blaugrana.booking.payment;

import java.util.Map;
import java.util.UUID;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

public class HttpPaymentGateway implements PaymentGateway {

    private final WebClient client;

    public HttpPaymentGateway(WebClient.Builder builder, String baseUrl) {
        this.client = builder.baseUrl(baseUrl).build();
    }

    @Override
    public Mono<Void> requestPayment(String paymentRef, UUID orderId, int amountCents, String scenario) {
        return client.post().uri("/payments")
                .bodyValue(scenario == null
                        ? Map.of("paymentRef", paymentRef, "orderId", orderId.toString(), "amountCents", amountCents)
                        : Map.of("paymentRef", paymentRef, "orderId", orderId.toString(), "amountCents", amountCents, "scenario", scenario))
                .retrieve().toBodilessEntity().then();
    }

    @Override
    public Mono<Void> refund(String paymentRef) {
        return client.post().uri("/refunds").bodyValue(Map.of("paymentRef", paymentRef))
                .retrieve().toBodilessEntity().then();
    }
}
