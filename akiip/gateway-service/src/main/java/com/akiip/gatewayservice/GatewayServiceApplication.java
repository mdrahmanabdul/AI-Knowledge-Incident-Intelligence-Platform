package com.akiip.gatewayservice;

import com.akiip.commons.security.EnableAkiipSecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Day 27: the API gateway, the single entry point for browsers and integrations (port 8080).
 * Validates the JWT at the edge, rate-limits per user, adds a request id, routes /api/** to the right service
 * (streaming answers and uploads pass straight through), never exposes /internal/**, and can serve the web app.
 */
@SpringBootApplication
@EnableAkiipSecurity
@ConfigurationPropertiesScan
public class GatewayServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayServiceApplication.class, args);
    }
}
