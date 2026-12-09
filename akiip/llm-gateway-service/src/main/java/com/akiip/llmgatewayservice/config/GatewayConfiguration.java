package com.akiip.llmgatewayservice.config;

import com.akiip.commons.redaction.PiiRedactor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration(proxyBeanMethods = false)
class GatewayConfiguration {

    /** Same key as the other services, so a placeholder means the same value everywhere. */
    @Bean
    PiiRedactor piiRedactor(@Value("${akiip.redaction.hmac-key}") String hmacKey) {
        return new PiiRedactor(hmacKey);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Streamed generations wait on the model most of the time: virtual threads. */
    @Bean(destroyMethod = "close")
    ExecutorService streamingExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
