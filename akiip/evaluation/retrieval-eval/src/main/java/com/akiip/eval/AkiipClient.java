package com.akiip.eval;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** Minimal HTTP client for the evaluation: a Keycloak token, then /api/v1/search and /api/v1/query. */
final class AkiipClient {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final JsonMapper json;
    private final String api;
    private final String token;

    AkiipClient(JsonMapper json, String api, String keycloak, String user, String password) throws IOException, InterruptedException {
        this.json = json;
        this.api = api;
        String form = "client_id=akiip-cli&grant_type=password&username=" + enc(user) + "&password=" + enc(password);
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                        URI.create(keycloak + "/realms/akiip/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Keycloak login failed (" + response.statusCode() + "): " + response.body());
        }
        this.token = json.readTree(response.body()).get("access_token").asString();
    }

    record Timed(JsonNode body, long millis) {
    }

    Timed post(String path, Map<String, Object> body, Duration timeout) throws IOException, InterruptedException {
        long start = System.nanoTime();
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(api + path))
                .timeout(timeout)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
        long millis = (System.nanoTime() - start) / 1_000_000;
        if (response.statusCode() != 200) {
            throw new IOException(path + " returned " + response.statusCode() + ": " + response.body());
        }
        return new Timed(json.readTree(response.body()), millis);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
