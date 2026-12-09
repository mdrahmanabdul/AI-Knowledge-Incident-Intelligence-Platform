package com.akiip.llmgatewayservice;

import com.akiip.commons.security.EnableAkiipSecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Day 20: the LLM gateway, the only service that talks to a model. Every other service sends its prompts here
 * (with the user's token), so routing, quotas, usage accounting, caching and fallback live in one place.
 */
@SpringBootApplication
@EnableAkiipSecurity
@ConfigurationPropertiesScan
@EnableScheduling   // hourly removal of expired cache rows
public class LlmGatewayServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(LlmGatewayServiceApplication.class, args);
    }
}
