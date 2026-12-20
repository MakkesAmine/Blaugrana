package io.github.makkesamine.blaugrana.booking.payment;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Reached by the payment provider only. It carries no login: the signature is the proof. */
@RestController
public class WebhookController {

    private final PaymentWebhookService service;

    public WebhookController(PaymentWebhookService service) {
        this.service = service;
    }

    @PostMapping("/internal/payments/webhook")
    Mono<ResponseEntity<Map<String, String>>> receive(@RequestBody String body, @RequestHeader(value = "X-Signature", required = false) String signature) {
        return service.handle(body, signature)
                .map(r -> ResponseEntity.ok(Map.of("result", r.name())))
                .onErrorResume(PaymentWebhookService.InvalidSignature.class, e -> Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()))
                .onErrorResume(IllegalArgumentException.class, e -> Mono.just(ResponseEntity.badRequest().build()));
    }
}
