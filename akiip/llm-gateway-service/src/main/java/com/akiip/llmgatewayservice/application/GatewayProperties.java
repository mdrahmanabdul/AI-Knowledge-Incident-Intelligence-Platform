package com.akiip.llmgatewayservice.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * akiip.gateway.* (Day 20, explained in application.properties).
 *
 * @param routes             per purpose (ANSWER, REWRITE, ...): which model, limits and whether answers are cached
 * @param defaultRoute       used for purposes without their own route
 * @param tenantDailyTokens  tokens (prompt + completion, cache hits excluded) a tenant may use per UTC day
 * @param userDailyTokens    tokens one user may use per UTC day
 * @param cacheTtl           how long a cached answer is reused
 * @param maxPromptChars     longest accepted prompt (system + messages)
 * @param retries            extra attempts on the main model before the fallback model is tried
 * @param redactPrompts      run the PII redactor over every message before it leaves the platform (defence in depth)
 */
@ConfigurationProperties(prefix = "akiip.gateway")
public record GatewayProperties(Map<String, Route> routes,
                                @DefaultValue Route defaultRoute,
                                @DefaultValue("2000000") long tenantDailyTokens,
                                @DefaultValue("300000") long userDailyTokens,
                                @DefaultValue("24h") Duration cacheTtl,
                                @DefaultValue("200000") int maxPromptChars,
                                @DefaultValue("1") int retries,
                                @DefaultValue("true") boolean redactPrompts) {

    /**
     * @param model           model name at the provider (e.g. qwen3:4b)
     * @param fallbackModel   tried when the model keeps failing; null = none
     * @param temperature     used when the caller sends none
     * @param maxTokens       upper limit for the answer length
     * @param cacheable       identical requests (same tenant, prompt, model, settings) are answered from the cache
     * @param disableThinking append Qwen3's "/no_think" switch to the system prompt
     */
    public record Route(@DefaultValue("qwen3:4b") String model, String fallbackModel,
                        @DefaultValue("0.2") double temperature, @DefaultValue("1000") int maxTokens,
                        @DefaultValue("false") boolean cacheable, @DefaultValue("true") boolean disableThinking) {
    }

    public GatewayProperties {
        routes = routes == null ? Map.of() : Map.copyOf(routes);
        if (retries < 0 || retries > 3) {
            throw new IllegalArgumentException("akiip.gateway.retries must be 0..3");
        }
    }

    /** The route of a purpose (case-insensitive), or the default route. */
    public Map.Entry<String, Route> routeFor(String purpose) {
        String key = purpose == null ? "" : purpose.strip().toUpperCase(Locale.ROOT);
        for (Map.Entry<String, Route> route : routes.entrySet()) {
            if (route.getKey().equalsIgnoreCase(key)) {
                return Map.entry(key, route.getValue());
            }
        }
        return Map.entry("DEFAULT", defaultRoute);
    }
}
