package io.github.makkesamine.blaugrana.booking.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher(Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8());

    @Test
    void hashingRunsOnItsOwnThreadsAndStillVerifies() {
        String hash = hasher.hash("a-long-test-password").block();
        String thread = hasher.matches("a-long-test-password", hash).map(ok -> ok + " " + Thread.currentThread().getName()).block();
        assertThat(thread).startsWith("true password-");
        assertThat(hasher.matches("another-password", hash).block()).isFalse();
        hasher.stop();
    }
}
