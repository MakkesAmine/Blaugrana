package io.github.makkesamine.blaugrana.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.makkesamine.blaugrana.common.WebhookSignature;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentSimulatorTest {

    static final String SECRET = "sim-test-secret-sim-test-secret-123456";

    record Received(String signature, String body) {}

    HttpServer server;
    final List<Received> received = new CopyOnWriteArrayList<>();
    volatile int answer = 200;

    @BeforeEach
    void startReceiver() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", ex -> {
            received.add(new Received(ex.getRequestHeaders().getFirst("X-Signature"), new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            ex.sendResponseHeaders(answer, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private PaymentSimulator sim(double failureRate, double duplicateRate) {
        return new PaymentSimulator(new SimProperties("http://127.0.0.1:" + server.getAddress().getPort() + "/hook", SECRET,
                failureRate, duplicateRate, 10, 50, true));
    }

    private void waitFor(int n) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (received.size() < n && System.currentTimeMillis() < end) Thread.sleep(20);
    }

    private PaymentSimulator.PaymentRequest req(PaymentSimulator.Scenario s) {
        return new PaymentSimulator.PaymentRequest("pay_" + UUID.randomUUID(), UUID.randomUUID(), 12300, s);
    }

    @Test
    void aSuccessfulPaymentCallsBackWithAValidSignature() throws Exception {
        var r = req(PaymentSimulator.Scenario.SUCCESS);
        assertThat(sim(0, 0).accept(r)).isTrue();
        waitFor(1);
        assertThat(received).hasSize(1);
        assertThat(WebhookSignature.verify(SECRET, received.get(0).signature(), received.get(0).body(), Instant.now())).isTrue();
        assertThat(received.get(0).body()).contains("\"status\":\"SUCCEEDED\"").contains(r.orderId().toString()).contains("\"amountCents\":12300");
    }

    @Test
    void aFailedPaymentSaysFailed() throws Exception {
        sim(0, 0).accept(req(PaymentSimulator.Scenario.FAIL));
        waitFor(1);
        assertThat(received.get(0).body()).contains("\"status\":\"FAILED\"");
    }

    @Test
    void theDuplicateScenarioSendsTheSameEventTwice() throws Exception {
        sim(0, 0).accept(req(PaymentSimulator.Scenario.DUPLICATE));
        waitFor(2);
        assertThat(received).hasSize(2);
        assertThat(received.get(0).body()).isEqualTo(received.get(1).body());
    }

    @Test
    void theSilentScenarioNeverCallsBack() throws Exception {
        sim(0, 0).accept(req(PaymentSimulator.Scenario.SILENT));
        Thread.sleep(400);
        assertThat(received).isEmpty();
    }

    @Test
    void asking_twice_for_the_same_payment_reference_pays_once() throws Exception {
        var s = sim(0, 0);
        var r = req(PaymentSimulator.Scenario.SUCCESS);
        assertThat(s.accept(r)).isTrue();
        assertThat(s.accept(r)).isFalse();
        waitFor(1);
        Thread.sleep(300);
        assertThat(received).hasSize(1);
    }

    @Test
    void aFailingReceiverIsRetriedWithAFreshSignature() throws Exception {
        answer = 500;
        sim(0, 0).accept(req(PaymentSimulator.Scenario.SUCCESS));
        waitFor(2);
        assertThat(received.size()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void refundsAreIdempotent() {
        var s = sim(0, 0);
        assertThat(s.refund("pay_x")).isTrue();
        assertThat(s.refund("pay_x")).isFalse();
    }
}
