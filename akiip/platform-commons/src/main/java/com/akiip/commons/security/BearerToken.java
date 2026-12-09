package com.akiip.commons.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Optional;

/**
 * The caller's access token, for service-to-service calls made on the user's behalf (Day 20 "token relay"):
 * query-service -> llm-gateway-service, incident-intelligence-service -> query-service / llm-gateway-service.
 * The receiving service validates it like any user call, so tenant, groups, quotas and audit stay per user.
 *
 * <p>Code running on another thread (streamed answers) must carry the security context over, e.g. with
 * {@code DelegatingSecurityContextRunnable}.
 */
public final class BearerToken {

    private BearerToken() {
    }

    public static Optional<String> current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            return Optional.of(jwt.getToken().getTokenValue());
        }
        return Optional.empty();
    }
}
