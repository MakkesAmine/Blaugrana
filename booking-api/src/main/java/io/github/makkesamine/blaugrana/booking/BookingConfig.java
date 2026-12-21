package io.github.makkesamine.blaugrana.booking;

import io.github.makkesamine.blaugrana.booking.order.OrderEvents;
import io.github.makkesamine.blaugrana.booking.order.OrderMaintenance;
import io.github.makkesamine.blaugrana.booking.outbox.OutboxRelay;
import io.github.makkesamine.blaugrana.booking.payment.HttpPaymentGateway;
import io.github.makkesamine.blaugrana.booking.payment.PaymentGateway;
import io.github.makkesamine.blaugrana.booking.payment.PaymentProperties;
import io.github.makkesamine.blaugrana.booking.reservation.ReservationEngine;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
@EnableConfigurationProperties(PaymentProperties.class)
public class BookingConfig {

    @Bean
    @ConditionalOnMissingBean(PaymentGateway.class)
    PaymentGateway paymentGateway(PaymentProperties props) {
        return new HttpPaymentGateway(WebClient.builder(), props.simUrl());
    }

    @Bean
    OutboxRelay outboxRelay(DatabaseClient db, TransactionalOperator tx, KafkaTemplate<String, String> kafka) {
        return new OutboxRelay(db, tx, kafka);
    }

    @Bean
    OrderMaintenance orderMaintenance(DatabaseClient db, TransactionalOperator tx, ReservationEngine engine, OrderEvents events,
            @Value("${blaugrana.order.payment-timeout:PT15M}") Duration timeout,
            io.github.makkesamine.blaugrana.booking.pass.SeasonPassService passes) {
        return new OrderMaintenance(db, tx, engine, events, timeout, passes);
    }

    @Bean
    KafkaAdmin.NewTopics orderTopics() {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name("order.created").partitions(3).replicas(1).build(),
                TopicBuilder.name("order.paid").partitions(3).replicas(1).build(),
                TopicBuilder.name("order.failed").partitions(3).replicas(1).build(),
                TopicBuilder.name("order.expired").partitions(3).replicas(1).build(),
                TopicBuilder.name("order.refunded").partitions(3).replicas(1).build(),
                TopicBuilder.name("order.canceled").partitions(3).replicas(1).build());
    }

    /** Background jobs start once the application is ready (tests switch them off to stay in control). */
    @Bean
    Starter starter(OutboxRelay relay, OrderMaintenance maintenance, @Value("${blaugrana.jobs.enabled:true}") boolean enabled) {
        return new Starter(relay, maintenance, enabled);
    }

    static class Starter {
        private final OutboxRelay relay;
        private final OrderMaintenance maintenance;
        private final boolean enabled;

        Starter(OutboxRelay relay, OrderMaintenance maintenance, boolean enabled) {
            this.relay = relay;
            this.maintenance = maintenance;
            this.enabled = enabled;
        }

        @EventListener(ApplicationReadyEvent.class)
        void onReady() {
            if (enabled) {
                relay.start(Duration.ofMillis(200));
                maintenance.start();
            }
        }
    }
}
