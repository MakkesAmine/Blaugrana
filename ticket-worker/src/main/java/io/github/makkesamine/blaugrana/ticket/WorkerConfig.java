package io.github.makkesamine.blaugrana.ticket;

import io.github.makkesamine.blaugrana.common.QrToken;
import java.security.PrivateKey;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class WorkerConfig {

    @Bean
    PrivateKey qrSigningKey(@Value("${ticket-worker.qr-private-key:}") String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("ticket-worker.qr-private-key is missing (set BLAUGRANA_QR_PRIVATE_KEY: an Ed25519 key, PKCS8, base64)");
        }
        return QrToken.privateKeyFromBase64(key);
    }

    /** Three tries, then the message goes to "<topic>.dlt" so it can be looked at without blocking the others. */
    @Bean
    DefaultErrorHandler errorHandler(KafkaOperations<Object, Object> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka, (record, ex) -> new TopicPartition(record.topic() + ".dlt", record.partition()));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(300, 3));
    }

    @Bean
    KafkaAdmin.NewTopics workerTopics() {
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name("order.paid").partitions(3).replicas(1).build(),
                TopicBuilder.name("order.paid.dlt").partitions(3).replicas(1).build());
    }
}
