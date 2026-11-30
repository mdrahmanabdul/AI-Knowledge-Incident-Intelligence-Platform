package com.akiip.commons.web;

import com.akiip.commons.security.CurrentUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Puts {@code tenantId} and {@code user} into the logging MDC for the duration of each
 * authenticated request, so every log line shows who it was for.
 * Runs after the Spring Security filter chain (default filter order), when the user is known.
 */
public class RequestContextMdcFilter extends OncePerRequestFilter {

    public static final String MDC_TENANT = "tenantId";
    public static final String MDC_USER = "user";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
            MDC.put(MDC_USER, jwtAuthentication.getName());
            String tenant = jwtAuthentication.getToken().getClaimAsString(CurrentUser.TENANT_CLAIM);
            if (tenant != null) {
                MDC.put(MDC_TENANT, tenant);
            }
        }
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_USER);
            MDC.remove(MDC_TENANT);
        }
    }
}
