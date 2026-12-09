package com.akiip.adminservice.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * akiip.admin.*
 *
 * @param pricePerMillionTokens price in USD per million tokens (prompt + completion) per model, for the cost report.
 *                              Local models (Ollama) cost nothing per token: leave them out (0).
 */
@ConfigurationProperties(prefix = "akiip.admin")
public record AdminProperties(Map<String, Double> pricePerMillionTokens) {

    public AdminProperties {
        pricePerMillionTokens = pricePerMillionTokens == null ? Map.of() : Map.copyOf(pricePerMillionTokens);
    }
}
