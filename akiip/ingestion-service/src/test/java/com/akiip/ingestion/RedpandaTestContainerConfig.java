package com.akiip.ingestion;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.redpanda.RedpandaContainer;

/**
 * Starts Redpanda (Kafka-compatible, same image as docker-compose.yml) for tests.
 * {@code @ServiceConnection} points spring.kafka.bootstrap-servers at it automatically.
 */
@TestConfiguration(proxyBeanMethods = false)
public class RedpandaTestContainerConfig {

    @Bean
    @ServiceConnection
    RedpandaContainer redpanda() {
        return new RedpandaContainer("redpandadata/redpanda:v26.2.6");
    }
}
