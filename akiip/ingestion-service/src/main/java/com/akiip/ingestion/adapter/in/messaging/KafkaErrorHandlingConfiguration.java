package com.akiip.ingestion.adapter.in.messaging;

import com.akiip.ingestion.application.PipelineFailureService;
import com.akiip.ingestion.application.events.EventTypes;
import com.akiip.ingestion.application.events.MalformedEventException;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.util.Map;

/**
 * What happens when a pipeline worker (parse, chunk, embed) throws:
 *
 * <pre>
 * attempt 1 fails -> wait -> retry 1 -> retry 2 -> retry 3 fails
 *   -> copy the message to "&lt;topic&gt;.dlq" (with the exception in its headers)
 *   -> mark document version + ingestion job FAILED, with the stage that failed
 *   -> move on to the next message (one broken file never blocks the partition)
 * </pre>
 *
 * A malformed message (not JSON / missing fields) skips the retries: retrying can't fix it.
 * Spring Boot plugs this {@link DefaultErrorHandler} bean into every {@code @KafkaListener}.
 */
@Configuration(proxyBeanMethods = false)
public class KafkaErrorHandlingConfiguration {

    /** Which pipeline stage consumes which topic (shown in the job's error sample). */
    static final Map<String, String> STAGE_BY_TOPIC = Map.of(
            EventTypes.DOCUMENT_RAW, "PARSE",
            EventTypes.DOCUMENT_PARSED, "CHUNK",
            EventTypes.DOCUMENT_CHUNKED, "EMBED");

    private static final Logger log = LoggerFactory.getLogger(KafkaErrorHandlingConfiguration.class);

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka,
                                          PipelineFailureService failures,
                                          @Value("${akiip.pipeline.retries:3}") int retries,
                                          @Value("${akiip.pipeline.retry-interval-ms:2000}") long retryIntervalMs) {
        // DLQ = original topic + ".dlq"; partition -1 = let Kafka choose
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafka,
                (record, exception) -> new TopicPartition(record.topic() + ".dlq", -1));

        ConsumerRecordRecoverer recoverer = (record, exception) -> {
            deadLetters.accept(record, exception);
            String stage = STAGE_BY_TOPIC.get(record.topic());
            if (stage != null) {
                failures.recordFailure(stage, String.valueOf(record.value()), exception, retries);
            }
        };

        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, new FixedBackOff(retryIntervalMs, retries));
        handler.addNotRetryableExceptions(MalformedEventException.class);
        handler.setRetryListeners((record, exception, deliveryAttempt) ->
                log.warn("Attempt {} for {}-{}@{} failed: {}", deliveryAttempt, record.topic(),
                        record.partition(), record.offset(), exception.getMessage()));
        return handler;
    }
}
