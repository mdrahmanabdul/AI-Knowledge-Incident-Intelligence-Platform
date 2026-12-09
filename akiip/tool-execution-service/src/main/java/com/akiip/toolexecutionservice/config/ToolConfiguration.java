package com.akiip.toolexecutionservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
class ToolConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
