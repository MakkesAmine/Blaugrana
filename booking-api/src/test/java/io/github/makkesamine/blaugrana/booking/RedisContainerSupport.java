package io.github.makkesamine.blaugrana.booking;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/** One real Redis for all the tests of the module (started once, stopped when the JVM ends). */
public abstract class RedisContainerSupport {

    protected static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8.8.6").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }
}
