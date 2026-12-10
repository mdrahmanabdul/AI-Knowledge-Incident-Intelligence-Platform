package com.akiip.incidentintelligenceservice.adapter.out.http;

import com.akiip.incidentintelligenceservice.application.ServiceTokens;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

/**
 * The incident bot's token (Day 22): OAuth2 client credentials against Keycloak (client akiip-incident-bot, a
 * service account in group sre, tenant claim of the dev tenant). Cached until 30 seconds before it expires.
 */
@Component
class KeycloakServiceTokens implements ServiceTokens {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json;
    private final String tokenUrl;
    private final String clientId;
    private final String clientSecret;
    private String token;
    private Instant expiresAt = Instant.EPOCH;

    KeycloakServiceTokens(JsonMapper json,
                          @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
                          @Value("${akiip.incidents.bot.token-url:}") String tokenUrl,
                          @Value("${akiip.incidents.bot.client-id:akiip-incident-bot}") String clientId,
                          @Value("${akiip.incidents.bot.client-secret:}") String clientSecret) {
        this.json = json;
        // In containers the issuer (http://localhost:8180/...) is not reachable: Day 30 sets token-url to http://keycloak:8080/...
        this.tokenUrl = tokenUrl == null || tokenUrl.isBlank() ? issuer + "/protocol/openid-connect/token" : tokenUrl;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    @Override
    public synchronized String token() {
        if (token != null && Instant.now().isBefore(expiresAt.minusSeconds(30))) {
            return token;
        }
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalStateException("The incident bot is not configured (akiip.incidents.bot.client-secret)");
        }
        String form = "grant_type=client_credentials&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&client_secret=" + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8);
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(tokenUrl))
                    .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Keycloak refused the incident bot (" + response.statusCode() + ")");
            }
            JsonNode body = json.readTree(response.body());
            token = body.get("access_token").asString();
            expiresAt = Instant.now().plusSeconds(body.path("expires_in").asLong(300));
            return token;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Keycloak is not reachable at " + tokenUrl, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}
