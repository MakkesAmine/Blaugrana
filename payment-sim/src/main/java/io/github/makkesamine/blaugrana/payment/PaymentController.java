package io.github.makkesamine.blaugrana.payment;

import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentController {

    public record RefundRequest(String paymentRef) {}

    @Configuration
    @EnableConfigurationProperties(SimProperties.class)
    static class Config {
        @Bean
        PaymentSimulator simulator(SimProperties props) {
            return new PaymentSimulator(props);
        }
    }

    private final PaymentSimulator simulator;

    public PaymentController(PaymentSimulator simulator) {
        this.simulator = simulator;
    }

    @PostMapping("/payments")
    ResponseEntity<Map<String, String>> pay(@RequestBody PaymentSimulator.PaymentRequest req) {
        if (req.paymentRef() == null || req.orderId() == null || req.amountCents() <= 0) {
            return ResponseEntity.badRequest().build();
        }
        simulator.accept(req);
        return ResponseEntity.accepted().body(Map.of("paymentRef", req.paymentRef(), "status", "PENDING"));
    }

    @PostMapping("/refunds")
    ResponseEntity<Map<String, String>> refund(@RequestBody RefundRequest req) {
        if (req.paymentRef() == null) return ResponseEntity.badRequest().build();
        simulator.refund(req.paymentRef());
        return ResponseEntity.ok(Map.of("paymentRef", req.paymentRef(), "status", "REFUNDED"));
    }
}
