package io.github.makkesamine.blaugrana.booking.auth;

import jakarta.annotation.PreDestroy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

/**
 * Argon2 is slow and memory hungry on purpose. It runs on a few threads of its own: on the threads that serve
 * the requests, a rush of log-ins when a sale opens would hold up everybody else (seat holds, the waiting room,
 * even the answers from Redis). The number of threads also bounds the memory used at once.
 */
@Component
public class PasswordHasher {

    private final PasswordEncoder encoder;
    private final Scheduler threads = Schedulers.newBoundedElastic(
            Math.max(2, Runtime.getRuntime().availableProcessors() / 2), 10_000, "password");

    public PasswordHasher(PasswordEncoder encoder) {
        this.encoder = encoder;
    }

    public Mono<String> hash(String password) {
        return Mono.fromCallable(() -> encoder.encode(password)).subscribeOn(threads);
    }

    public Mono<Boolean> matches(String password, String hash) {
        return Mono.fromCallable(() -> encoder.matches(password, hash)).subscribeOn(threads);
    }

    @PreDestroy
    void stop() {
        threads.dispose();
    }
}
