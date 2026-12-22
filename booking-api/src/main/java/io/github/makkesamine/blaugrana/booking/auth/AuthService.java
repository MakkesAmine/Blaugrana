package io.github.makkesamine.blaugrana.booking.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

@Service
public class AuthService {

    public static class EmailTaken extends RuntimeException {}
    public static class BadCredentials extends RuntimeException {}
    public static class BadRefresh extends RuntimeException {}

    public record Session(String accessToken, long expiresInSeconds, UUID userId, String email, String role, String refreshToken) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    // checked against when the e-mail is unknown, so that timing does not reveal which e-mails exist
    private final String dummyHash;

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final PasswordHasher passwords;
    private final JwtEncoder jwt;
    private final AuthProperties props;
    private final Clock clock;
    // addresses given a role by the person who runs the server; nobody can give a role to themselves
    @org.springframework.beans.factory.annotation.Value("${blaugrana.roles.admins:}")
    private java.util.List<String> admins = java.util.List.of();
    @org.springframework.beans.factory.annotation.Value("${blaugrana.roles.stewards:}")
    private java.util.List<String> stewards = java.util.List.of();

    public AuthService(DatabaseClient db, TransactionalOperator tx, PasswordEncoder encoder, PasswordHasher passwords, JwtEncoder jwt,
            AuthProperties props, Clock clock) {
        this.db = db;
        this.tx = tx;
        this.passwords = passwords;
        this.jwt = jwt;
        this.props = props;
        this.clock = clock;
        this.dummyHash = encoder.encode("not-a-real-password");
    }

    public Mono<Session> register(String email, String password) {
        UUID id = UUID.randomUUID();
        return passwords.hash(password)
                .flatMap(hash -> db.sql("INSERT INTO app_user (id, email, password_hash) VALUES (:i, :e, :h)")
                        .bind("i", id).bind("e", email.trim()).bind("h", hash).fetch().rowsUpdated())
                .onErrorMap(DataIntegrityViolationException.class, e -> new EmailTaken())
                .then(Mono.defer(() -> startSession(id, email.trim(), UUID.randomUUID())));
    }

    public Mono<Session> login(String email, String password) {
        return db.sql("SELECT id, email, password_hash FROM app_user WHERE lower(email) = lower(:e)").bind("e", email.trim())
                .map(r -> new String[] {r.get("id", UUID.class).toString(), r.get("email", String.class), r.get("password_hash", String.class)}).one()
                .switchIfEmpty(Mono.fromSupplier(() -> new String[] {null, null, dummyHash}))
                // the unknown address costs a hash too, so that timing does not tell which addresses exist
                .flatMap(u -> passwords.matches(password, u[2]).flatMap(ok -> ok && u[0] != null
                        ? startSession(UUID.fromString(u[0]), u[1], UUID.randomUUID())
                        : Mono.error(new BadCredentials())));
    }

    /** Rotation: the presented token is used up and a new one of the same family is issued. */
    public Mono<Session> refresh(String token) {
        if (token == null || token.isBlank()) return Mono.error(new BadRefresh());
        Mono<Session> work = db.sql("SELECT r.id, r.user_id, r.family, r.expires_at, r.revoked_at, u.email FROM refresh_token r"
                        + " JOIN app_user u ON u.id = r.user_id WHERE r.token_hash = :h FOR UPDATE OF r").bind("h", hash(token))
                .map(r -> new Object[] {r.get("id", UUID.class), r.get("user_id", UUID.class), r.get("family", UUID.class),
                        r.get("expires_at", java.time.OffsetDateTime.class), r.get("revoked_at", java.time.OffsetDateTime.class), r.get("email", String.class)})
                .one().switchIfEmpty(Mono.error(new BadRefresh()))
                .flatMap(r -> {
                    UUID family = (UUID) r[2];
                    if (r[4] != null) { // a used token came back: someone copied it. Cut the whole family.
                        return revokeFamily(family).then(Mono.<Session>error(new BadRefresh()));
                    }
                    if (((java.time.OffsetDateTime) r[3]).toInstant().isBefore(clock.instant())) return Mono.error(new BadRefresh());
                    return db.sql("UPDATE refresh_token SET revoked_at = now() WHERE id = :i").bind("i", r[0]).fetch().rowsUpdated()
                            .then(startSession((UUID) r[1], (String) r[5], family));
                });
        return tx.transactional(work).onErrorResume(BadRefresh.class, e -> revokeIfReplayed(token).then(Mono.error(e)));
    }

    /** The transaction above rolled back before it could revoke the family: do it here. */
    private Mono<Void> revokeIfReplayed(String token) {
        return db.sql("SELECT family FROM refresh_token WHERE token_hash = :h AND revoked_at IS NOT NULL").bind("h", hash(token))
                .map(r -> r.get("family", UUID.class)).one().flatMap(this::revokeFamily).then();
    }

    public Mono<Void> logout(String token) {
        if (token == null) return Mono.empty();
        return db.sql("SELECT family FROM refresh_token WHERE token_hash = :h").bind("h", hash(token))
                .map(r -> r.get("family", UUID.class)).one().flatMap(this::revokeFamily).then();
    }

    private Mono<Void> revokeFamily(UUID family) {
        return db.sql("UPDATE refresh_token SET revoked_at = now() WHERE family = :f AND revoked_at IS NULL").bind("f", family)
                .fetch().rowsUpdated().then();
    }

    private Mono<Session> startSession(UUID user, String email, UUID family) {
        return roleOf(user, email).flatMap(role -> {
            byte[] raw = new byte[32];
            RANDOM.nextBytes(raw);
            String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
            Instant now = clock.instant();
            String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), JwtClaimsSet.builder()
                    .subject(user.toString()).claim("email", email).claim("roles", java.util.List.of(role))
                    .issuedAt(now).expiresAt(now.plus(props.accessTtl())).build())).getTokenValue();
            return db.sql("INSERT INTO refresh_token (user_id, family, token_hash, expires_at) VALUES (:u, :f, :h, :e)")
                    .bind("u", user).bind("f", family).bind("h", hash(refresh))
                    .bind("e", java.time.OffsetDateTime.ofInstant(now.plus(props.refreshTtl()), java.time.ZoneOffset.UTC))
                    .fetch().rowsUpdated()
                    .thenReturn(new Session(access, props.accessTtl().toSeconds(), user, email, role, refresh));
        });
    }

    private Mono<String> roleOf(UUID user, String email) {
        String listed = listed(admins, email) ? "ADMIN" : listed(stewards, email) ? "STEWARD" : null;
        if (listed != null) {
            return db.sql("UPDATE app_user SET role = :r WHERE id = :u").bind("r", listed).bind("u", user).fetch().rowsUpdated()
                    .thenReturn(listed);
        }
        return db.sql("SELECT role FROM app_user WHERE id = :u").bind("u", user).map(r -> r.get("role", String.class)).one();
    }

    private static boolean listed(java.util.List<String> list, String email) {
        return list.stream().anyMatch(a -> a.trim().equalsIgnoreCase(email));
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
