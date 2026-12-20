package io.github.makkesamine.blaugrana.common;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Optional;

/**
 * The text inside a ticket QR code: {@code base64url(payload).base64url(Ed25519 signature)}, where the
 * payload is "ticketId|matchId|seatId|nonce". Only the ticket service holds the private key; anyone with
 * the public key can check a code, and a forged code fails.
 */
public final class QrToken {

    public record Payload(String ticketId, long matchId, int seatId, String nonce) {}

    private QrToken() {}

    public static String create(PrivateKey key, Payload p) {
        String payload = p.ticketId() + "|" + p.matchId() + "|" + p.seatId() + "|" + p.nonce();
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        byte[] body = payload.getBytes(StandardCharsets.UTF_8);
        return b64.encodeToString(body) + "." + b64.encodeToString(sign(key, body));
    }

    public static Optional<Payload> verify(PublicKey key, String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 2) return Optional.empty();
            Base64.Decoder b64 = Base64.getUrlDecoder();
            byte[] body = b64.decode(parts[0]);
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key);
            s.update(body);
            if (!s.verify(b64.decode(parts[1]))) return Optional.empty();
            String[] f = new String(body, StandardCharsets.UTF_8).split("\\|");
            return Optional.of(new Payload(f[0], Long.parseLong(f[1]), Integer.parseInt(f[2]), f[3]));
        } catch (GeneralSecurityException | RuntimeException e) {
            return Optional.empty();
        }
    }

    public static PrivateKey privateKeyFromBase64(String pkcs8Base64) {
        try {
            return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pkcs8Base64.trim())));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("invalid Ed25519 private key", e);
        }
    }

    public static PublicKey publicKeyFromBase64(String x509Base64) {
        try {
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(x509Base64.trim())));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("invalid Ed25519 public key", e);
        }
    }

    private static byte[] sign(PrivateKey key, byte[] data) {
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(key);
            s.update(data);
            return s.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
