package io.github.makkesamine.blaugrana.booking;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * The test mailbox, for development and demonstrations only: no real e-mail is ever sent. It does not exist
 * unless blaugrana.test-mailbox is true, because whoever reads it can reset the account's password.
 */
@RestController
@ConditionalOnProperty(name = "blaugrana.test-mailbox", havingValue = "true")
public class DevMailController {

    public record Mail(String subject, String body) {}

    private final DatabaseClient db;

    public DevMailController(DatabaseClient db) {
        this.db = db;
    }

    @GetMapping("/api/dev/mail")
    Mono<List<Mail>> mail(@RequestParam String email) {
        return db.sql("SELECT subject, body FROM test_mail WHERE lower(to_email) = lower(:e) ORDER BY id DESC LIMIT 5").bind("e", email)
                .map(r -> new Mail(r.get("subject", String.class), r.get("body", String.class))).all().collectList();
    }
}
