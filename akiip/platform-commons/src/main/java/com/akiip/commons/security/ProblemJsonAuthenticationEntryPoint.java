package com.akiip.commons.security;

import com.akiip.commons.web.ProblemJson;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/**
 * 401 responses: missing, expired or invalid token.
 * Spring's BearerTokenAuthenticationEntryPoint sets the status and the standard
 * {@code WWW-Authenticate: Bearer ...} header; we add an RFC 9457 body.
 */
public class ProblemJsonAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final BearerTokenAuthenticationEntryPoint delegate = new BearerTokenAuthenticationEntryPoint();

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException, ServletException {
        delegate.commence(request, response, authException);
        String detail = authException instanceof InvalidBearerTokenException
                ? "The access token is invalid or expired. Get a new token from Keycloak."
                : "Authentication is required. Send 'Authorization: Bearer <access token>'.";
        ProblemJson.write(response, response.getStatus(), "unauthorized", "Unauthorized", detail,
                request.getRequestURI());
    }
}
