package io.github.makkesamine.blaugrana.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Behaviour of the simulated provider. The webhook address is fixed by configuration, never taken from a
 * request, so nobody can make the simulator call an arbitrary address.
 */
@ConfigurationProperties("payment-sim")
public record SimProperties(String webhookUrl, String webhookSecret, double failureRate, double duplicateRate,
        long minDelayMs, long maxDelayMs, boolean scenariosEnabled) {

    public SimProperties {
        if (webhookSecret == null || webhookSecret.length() < 32) {
            throw new IllegalStateException("payment-sim.webhook-secret must be at least 32 characters (set BLAUGRANA_WEBHOOK_SECRET)");
        }
        webhookUrl = webhookUrl == null ? "http://127.0.0.1:8080/internal/payments/webhook" : webhookUrl;
        maxDelayMs = maxDelayMs == 0 ? 2000 : maxDelayMs;
    }
}
