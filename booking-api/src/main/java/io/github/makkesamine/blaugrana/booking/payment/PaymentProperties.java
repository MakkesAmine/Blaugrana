package io.github.makkesamine.blaugrana.booking.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("blaugrana.payment")
public record PaymentProperties(String webhookSecret, String simUrl) {
    public PaymentProperties {
        if (webhookSecret == null || webhookSecret.length() < 32) {
            throw new IllegalStateException("blaugrana.payment.webhook-secret must be at least 32 characters (set BLAUGRANA_WEBHOOK_SECRET)");
        }
        simUrl = simUrl == null ? "http://127.0.0.1:8081" : simUrl;
    }
}
