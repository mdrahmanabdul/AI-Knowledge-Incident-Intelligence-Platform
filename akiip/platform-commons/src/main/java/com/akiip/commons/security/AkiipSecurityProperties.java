package com.akiip.commons.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Settings under {@code akiip.security.*}.
 *
 * @param publicPaths        URL patterns reachable without a token (everything else needs a valid JWT)
 * @param corsAllowedOrigins Day 27: browser origins allowed to call this service directly (e.g. the web app on
 *                           http://localhost:5173). Empty = no CORS headers (same-origin through the API gateway only).
 */
@ConfigurationProperties(prefix = "akiip.security")
public record AkiipSecurityProperties(
        @DefaultValue({"/actuator/health/**", "/actuator/info", "/actuator/prometheus", "/error"}) List<String> publicPaths,
        @DefaultValue({}) List<String> corsAllowedOrigins) {

    public AkiipSecurityProperties {
        corsAllowedOrigins = corsAllowedOrigins == null ? List.of() : List.copyOf(corsAllowedOrigins);
    }
}
