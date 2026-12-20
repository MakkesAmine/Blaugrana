package io.github.makkesamine.blaugrana.booking.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("blaugrana.auth")
public record AuthProperties(String jwtSecret, Duration accessTtl, Duration refreshTtl, boolean secureCookie) {
    public AuthProperties {
        if (jwtSecret == null || jwtSecret.getBytes().length < 32) {
            throw new IllegalStateException("blaugrana.auth.jwt-secret must be at least 32 bytes (set BLAUGRANA_JWT_SECRET)");
        }
        accessTtl = accessTtl == null ? Duration.ofMinutes(15) : accessTtl;
        refreshTtl = refreshTtl == null ? Duration.ofDays(7) : refreshTtl;
    }
}
