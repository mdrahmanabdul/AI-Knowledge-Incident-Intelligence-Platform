package com.akiip.ingestion.adapter.out.messaging;

import com.akiip.ingestion.application.events.EventTypes;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Topics this service owns. Spring's KafkaAdmin creates them on startup if they don't exist.
 * 3 partitions = up to 3 parse workers can share the load; events of one document always go to
 * the same partition (key = documentId), so they are processed in order.
 * replicas(1) is for the single-node local Redpanda; a real cluster uses 3.
 *
 * {@code @EnableScheduling} switches on {@code @Scheduled} methods (the outbox relay).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class KafkaTopicsConfiguration {

    static final int PARTITIONS = 3;

    @Bean
    NewTopic documentRawTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_RAW).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic documentParsedTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_PARSED).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic documentChunkedTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_CHUNKED).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic documentIndexedTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_INDEXED).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic documentDeletedTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_DELETED).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic documentDeletedDeadLetterTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_DELETED_DLQ).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic documentChunkedDeadLetterTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_CHUNKED_DLQ).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic documentParsedDeadLetterTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_PARSED_DLQ).partitions(1).replicas(1).build();
    }

    @Bean
    NewTopic documentRawDeadLetterTopic() {
        return TopicBuilder.name(EventTypes.DOCUMENT_RAW_DLQ).partitions(1).replicas(1).build();
    }
}
