package com.shiprule.config;

import com.shiprule.audit.InvalidAuditEventException;
import com.shiprule.error.InfrastructureExceptionClassifier;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    @Bean
    public NewTopic auditEventsTopic(
            @Value("${shiprule.kafka.audit-topic:shiprule.audit.events}") String auditTopic,
            @Value("${shiprule.kafka.topic-partitions:1}") int partitions,
            @Value("${shiprule.kafka.topic-replicas:1}") int replicas
    ) {
        return TopicBuilder.name(auditTopic)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic auditEventsDltTopic(
            @Value("${shiprule.kafka.audit-dlt-topic:shiprule.audit.events.DLT}") String auditDltTopic,
            @Value("${shiprule.kafka.topic-partitions:1}") int partitions,
            @Value("${shiprule.kafka.topic-replicas:1}") int replicas
    ) {
        return TopicBuilder.name(auditDltTopic)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public DefaultErrorHandler kafkaErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,
            @Value("${shiprule.kafka.audit-dlt-topic:shiprule.audit.events.DLT}") String auditDltTopic
    ) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> new TopicPartition(auditDltTopic, 0)
        );
        recoverer.setFailIfSendResultIsError(true);

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, new FixedBackOff(1000L, 4L));
        errorHandler.addNotRetryableExceptions(InvalidAuditEventException.class);
        errorHandler.setBackOffFunction((record, exception) -> {
            if (hasTransientDatabaseCause(exception)) {
                // Keep retrying during PostgreSQL outages rather than advancing the consumer offset and losing audit rows.
                return new FixedBackOff(5000L, FixedBackOff.UNLIMITED_ATTEMPTS);
            }
            return null;
        });
        return errorHandler;
    }

    static boolean hasTransientDatabaseCause(Throwable throwable) {
        return InfrastructureExceptionClassifier.isTransientDatabaseFailure(throwable);
    }
}
