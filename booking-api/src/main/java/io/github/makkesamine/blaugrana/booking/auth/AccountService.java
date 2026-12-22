package io.github.makkesamine.blaugrana.booking.auth;

import io.github.makkesamine.blaugrana.booking.order.CancellationService;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Forgotten password and account closing. */
@Service
public class AccountService {

    public static class BadResetToken extends RuntimeException {}

    private static final SecureRandom RANDOM = new SecureRandom();

    private final DatabaseClient db;
    private final TransactionalOperator tx;
    private final PasswordHasher passwords;
    private final CancellationService cancellation;
    private final Clock clock;

    public AccountService(DatabaseClient db, TransactionalOperator tx, PasswordHasher passwords, CancellationService cancellation, Clock clock) {
        this.db = db;
        this.tx = tx;
        this.passwords = passwords;
        this.cancellation = cancellation;
        this.clock = clock;
    }

    private static String random() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    /** Completes the same way whether the address is known or not; only a known one receives a mail. */
    public Mono<Void> forgot(String email) {
        return db.sql("SELECT id, email FROM app_user WHERE lower(email) = lower(:e) AND deleted_at IS NULL").bind("e", email.trim())
                .map(r -> new Object[] {r.get("id", UUID.class), r.get("email", String.class)}).one()
                .flatMap(u -> {
                    String token = random();
                    return db.sql("INSERT INTO password_reset (token_hash, user_id, expires_at) VALUES (:h, :u, :e)")
                            .bind("h", AuthService.hash(token)).bind("u", u[0])
                            .bind("e", OffsetDateTime.ofInstant(clock.instant().plusSeconds(1800), ZoneOffset.UTC))
                            .fetch().rowsUpdated()
                            .then(db.sql("INSERT INTO test_mail (to_email, subject, body) VALUES (:t, 'Reset your password', :b)")
                                    .bind("t", u[1]).bind("b", "/reset?token=" + token).fetch().rowsUpdated());
                }).then();
    }

    /** Uses the token once, changes the password and ends every session of the account. */
    public Mono<Void> reset(String token, String password) {
        return passwords.hash(password).flatMap(hash -> replace(token, hash));
    }

    private Mono<Void> replace(String token, String hash) {
        Mono<Void> work = db.sql("UPDATE password_reset SET used_at = now() WHERE token_hash = :h AND used_at IS NULL AND expires_at > :now"
                        + " RETURNING user_id")
                .bind("h", AuthService.hash(token)).bind("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .map(r -> r.get("user_id", UUID.class)).one()
                .switchIfEmpty(Mono.error(new BadResetToken()))
                .flatMap(user -> db.sql("UPDATE app_user SET password_hash = :p WHERE id = :u").bind("p", hash).bind("u", user).fetch().rowsUpdated()
                        .then(db.sql("UPDATE password_reset SET used_at = now() WHERE user_id = :u AND used_at IS NULL").bind("u", user)
                                .fetch().rowsUpdated())
                        .then(db.sql("UPDATE refresh_token SET revoked_at = now() WHERE user_id = :u AND revoked_at IS NULL").bind("u", user)
                                .fetch().rowsUpdated())
                        .then());
        return tx.transactional(work);
    }

    /**
     * Closes the account: pending and upcoming unused orders are cancelled and refunded, then the person is
     * anonymised. Orders stay, because they are accounting records.
     */
    public Mono<Void> delete(UUID user, String password) {
        Mono<Void> check = db.sql("SELECT password_hash FROM app_user WHERE id = :u AND deleted_at IS NULL").bind("u", user)
                .map(r -> r.get("password_hash", String.class)).one()
                .filterWhen(h -> passwords.matches(password, h))
                .switchIfEmpty(Mono.error(new AuthService.BadCredentials())).then();
        Mono<Void> cancel = db.sql("SELECT o.id FROM orders o JOIN match m ON m.id = o.match_id WHERE o.user_id = :u"
                        + " AND (o.status = 'CREATED' OR (o.status = 'PAID' AND m.kickoff > now()"
                        + " AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.order_id = o.id AND t.status = 'USED')))")
                .bind("u", user).map(r -> r.get("id", UUID.class)).all()
                .concatMap(id -> cancellation.cancel(user, id, CancellationService.Why.ACCOUNT_CLOSED)).then();
        return check.then(cancel).then(passwords.hash(random())).flatMap(unusable -> tx.transactional(anonymise(user, unusable)));
    }

    private Mono<Void> anonymise(UUID user, String unusable) {
        String placeholder = "deleted-" + user + "@example.com";
        return Flux.concat(
                run("UPDATE test_mail SET to_email = 'deleted@example.com', body = '' WHERE to_email = (SELECT email FROM app_user WHERE id = :u)", user),
                run("UPDATE ticket SET holder_name = NULL WHERE order_id IN (SELECT id FROM orders WHERE user_id = :u)", user),
                run("DELETE FROM password_reset WHERE user_id = :u", user),
                run("UPDATE season_pass SET status = 'CANCELED' WHERE user_id = :u AND status IN ('PENDING', 'ACTIVE')", user),
                run("DELETE FROM refresh_token WHERE user_id = :u", user),
                db.sql("UPDATE app_user SET email = :e, password_hash = :p, role = 'USER', deleted_at = now() WHERE id = :u")
                        .bind("e", placeholder).bind("p", unusable).bind("u", user).fetch().rowsUpdated())
                .then();
    }

    private Mono<Long> run(String sql, UUID user) {
        return db.sql(sql).bind("u", user).fetch().rowsUpdated();
    }
}
