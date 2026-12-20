package io.github.makkesamine.blaugrana.common;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signature of a payment webhook: HMAC-SHA256 over "timestamp.body", sent as {@code t=<seconds>,v1=<hex>}.
 * The receiver checks the signature (constant time) and that the timestamp is recent, so a captured
 * message cannot be replayed later.
 */
public final class WebhookSignature {

    public static final Duration MAX_AGE = Duration.ofMinutes(5);

    private WebhookSignature() {}

    public static String sign(String secret, Instant at, String body) {
        long t = at.getEpochSecond();
        return "t=" + t + ",v1=" + hmacHex(secret, t + "." + body);
    }

    /** @return true if the header is well formed, recent enough, and matches the body. */
    public static boolean verify(String secret, String header, String body, Instant now) {
        if (header == null) return false;
        long t = -1;
        String v1 = null;
        for (String part : header.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) return false;
            if (kv[0].equals("t")) {
                try { t = Long.parseLong(kv[1]); } catch (NumberFormatException e) { return false; }
            } else if (kv[0].equals("v1")) {
                v1 = kv[1];
            }
        }
        if (t < 0 || v1 == null) return false;
        Instant sentAt = Instant.ofEpochSecond(t);
        if (Duration.between(sentAt, now).abs().compareTo(MAX_AGE) > 0) return false;
        byte[] expected = hmacHex(secret, t + "." + body).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, v1.getBytes(StandardCharsets.UTF_8));
    }

    private static String hmacHex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
