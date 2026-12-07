package com.akiip.ingestion.adapter.out.messaging;

import com.akiip.ingestion.adapter.out.persistence.OutboxEventEntity;
import com.akiip.ingestion.adapter.out.persistence.OutboxEventRepository;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The second half of the transactional outbox: moves rows from the {@code outbox} table to Kafka.
 *
 * <pre>
 * every second:  BEGIN
 *                SELECT up to 100 unpublished rows ... FOR UPDATE SKIP LOCKED
 *                for each row: send to topic = event_type, key = aggregate_id, WAIT for Kafka's ack
 *                              set published_at = now()
 *                COMMIT
 * </pre>
 *
 * Delivery is AT-LEAST-ONCE: if the app dies after Kafka acked but before COMMIT, the row is sent
 * again next time. Consumers must therefore be idempotent (the parse worker skips versions it has
 * already parsed). What can never happen: an event lost, or an event for data that was rolled back.
 *
 * Disable with {@code akiip.outbox.relay.enabled=false} (some tests do).
 */
@Component
@ConditionalOnProperty(prefix = "akiip.outbox.relay", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    static final int BATCH_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final long sendTimeoutMs;

    public OutboxRelay(OutboxEventRepository outbox, KafkaTemplate<String, String> kafka,
                       TransactionTemplate transaction,
                       @Value("${akiip.outbox.relay.send-timeout-ms:20000}") long sendTimeoutMs) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transaction = transaction;
        this.sendTimeoutMs = sendTimeoutMs;
    }

    @Scheduled(fixedDelayString = "${akiip.outbox.relay.interval-ms:1000}")
    public void relay() {
        try {
            Integer published;
            do {
                published = transaction.execute(status -> publishBatch());
            } while (published != null && published == BATCH_SIZE);   // more waiting? go again right away
        } catch (RuntimeException e) {
            // Kafka down or slow: nothing is lost, the rows stay unpublished and we retry next tick.
            log.warn("Outbox relay could not publish, will retry: {}", e.getMessage());
        }
    }

    private int publishBatch() {
        List<OutboxEventEntity> batch = outbox.lockNextBatch(BATCH_SIZE);
        for (OutboxEventEntity event : batch) {
            send(event);
            event.markPublished();   // saved on COMMIT (the entity is managed by this transaction)
        }
        if (!batch.isEmpty()) {
            log.info("Published {} outbox event(s) to Kafka", batch.size());
        }
        return batch.size();
    }

    private void send(OutboxEventEntity event) {
        ProducerRecord<String, String> record = new ProducerRecord<>(
                event.getEventType(),                 // topic
                event.getAggregateId().toString(),    // key: same document -> same partition -> in order
                event.getPayload());                  // value: the JSON payload
        record.headers().add("eventType", event.getEventType().getBytes(StandardCharsets.UTF_8));
        try {
            kafka.send(record).get(sendTimeoutMs, TimeUnit.MILLISECONDS);   // wait for the broker's ack
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing outbox event " + event.getId(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not acknowledge outbox event " + event.getId(), e);
        }
    }
}
