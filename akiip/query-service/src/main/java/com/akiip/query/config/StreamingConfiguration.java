package com.akiip.query.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.Executors;

/**
 * Day 16: streamed answers run on virtual threads. A streamed answer waits most of its time for the model
 * (seconds); a virtual thread costs almost nothing while it waits, so hundreds of open streams do not need
 * hundreds of platform threads.
 */
@Configuration(proxyBeanMethods = false)
class StreamingConfiguration {

    @Bean(destroyMethod = "close")
    java.util.concurrent.ExecutorService streamingExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
