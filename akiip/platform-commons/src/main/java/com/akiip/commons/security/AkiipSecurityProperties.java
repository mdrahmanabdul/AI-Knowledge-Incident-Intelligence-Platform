package com.akiip.commons.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Settings under {@code akiip.security.*}.
 *
 * @param publicPaths URL patterns reachable without a token (everything else needs a valid JWT)
 */
@ConfigurationProperties(prefix = "akiip.security")
public record AkiipSecurityProperties(
        @DefaultValue({"/actuator/health/**", "/actuator/info", "/error"}) List<String> publicPaths) {
}
