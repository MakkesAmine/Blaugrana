package io.github.makkesamine.blaugrana.booking.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.makkesamine.blaugrana.booking.RedisContainerSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Combinators;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

/**
 * For any sequence of reservations, releases, extensions, clock jumps and sweeps, the real Redis scripts
 * must agree with the plain-Java model: a seat never has two holders, a hold never has more than six
 * seats, a user never holds two reservations. The last test checks the checker: with a bug put in on
 * purpose, a violation must be found.
 */
class ReservationPropertiesTest extends RedisContainerSupport {

    static final ReactiveStringRedisTemplate REDIS_TEMPLATE;
    static final AtomicLong MATCHES = new AtomicLong(100_000);

    static {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        REDIS_TEMPLATE = new ReactiveStringRedisTemplate(factory);
    }

    @Provide
    Arbitrary<List<Op>> scenarios() {
        return scenariosArbitrary().list().ofMinSize(1).ofMaxSize(20);
    }

    static Arbitrary<Op> scenariosArbitrary() {
        Arbitrary<Integer> user = Arbitraries.integers().between(0, ModelChecker.USERS - 1);
        Arbitrary<List<Integer>> seats = Arbitraries.integers().between(1, ModelChecker.SEATS + 1).list().ofMinSize(0).ofMaxSize(7);
        Arbitrary<Integer> idem = Arbitraries.integers().between(0, 2).injectNull(0.7);
        Arbitrary<Op> reserve = Combinators.combine(user, seats, idem).as(Op.Reserve::new);
        Arbitrary<Op> release = Combinators.combine(user, Arbitraries.integers().between(0, 50)).as(Op.Release::new);
        Arbitrary<Op> extend = Combinators.combine(user, Arbitraries.integers().between(0, 50)).as(Op.Extend::new);
        Arbitrary<Op> advance = Arbitraries.integers().between(0, 600).map(Op.Advance::new);
        Arbitrary<Op> sweep = Arbitraries.just(new Op.Sweep());
        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(6, reserve), net.jqwik.api.Tuple.of(2, release), net.jqwik.api.Tuple.of(2, extend),
                net.jqwik.api.Tuple.of(3, advance), net.jqwik.api.Tuple.of(3, sweep));
    }

    @Property(tries = 10_000)
    void redisAlwaysAgreesWithTheModel(@ForAll("scenarios") List<Op> ops) {
        Optional<String> problem = new ModelChecker(REDIS_TEMPLATE, LuaScripts.standard(), MATCHES.incrementAndGet()).run(ops);
        assertThat(problem).as("disagreement between Redis and the model").isEmpty();
    }

    /** The checker must catch a real bug: a reserve script that forgets to refuse a seat already held. */
    @Test
    void aBugPutInOnPurposeIsDetected() {
        String buggy = LuaScripts.reserveSource().replace("if st ~= 0 then", "if false then");
        assertThat(buggy).isNotEqualTo(LuaScripts.reserveSource());
        LuaScripts buggyScripts = new LuaScripts("/lua", buggy);
        List<List<Op>> samples = new ArrayList<>(scenarios().sampleStream().limit(2000).toList());
        long caught = samples.stream()
                .filter(ops -> new ModelChecker(REDIS_TEMPLATE, buggyScripts, MATCHES.incrementAndGet()).run(ops).isPresent())
                .count();
        System.out.println("BUG_DETECTED_IN=" + caught + "_OF_" + samples.size());
        assertThat(caught).as("scenarios that expose the injected bug").isGreaterThan(100);
        // and the same scenarios pass with the real script
        long falseAlarms = samples.stream().limit(300)
                .filter(ops -> new ModelChecker(REDIS_TEMPLATE, LuaScripts.standard(), MATCHES.incrementAndGet()).run(ops).isPresent())
                .count();
        assertThat(falseAlarms).isZero();
    }
}
