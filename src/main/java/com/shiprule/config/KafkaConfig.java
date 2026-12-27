package com.shiprule.config;

import com.shiprule.audit.InvalidAuditEventException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.backoff.FixedBackOff;

import java.sql.SQLTransientException;

@Configuration
public class KafkaConfig {

    @Bean
    public NewTopic auditEventsTopic(
            @Value("${shiprule.kafka.audit-topic:shiprule.audit.events}") String auditTopic
    ) {
        return TopicBuilder.name(auditTopic)
                .partitions(1)
                .replicas(1)
                .build();
    }

    @Bean
    public NewTopic auditEventsDltTopic(
            @Value("${shiprule.kafka.audit-dlt-topic:shiprule.audit.events.DLT}") String auditDltTopic
    ) {
        return TopicBuilder.name(auditDltTopic)
                .partitions(1)
                .replicas(1)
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
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof TransientDataAccessException
                    || cursor instanceof DataAccessResourceFailureException
                    || cursor instanceof QueryTimeoutException
                    || cursor instanceof CannotCreateTransactionException
                    || cursor instanceof SQLTransientException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
