package com.akiip.incidentintelligenceservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration(proxyBeanMethods = false)
class IncidentConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Automatic briefings run in the background, so Alertmanager gets its 200 at once. */
    @Bean(destroyMethod = "close")
    ExecutorService backgroundExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
