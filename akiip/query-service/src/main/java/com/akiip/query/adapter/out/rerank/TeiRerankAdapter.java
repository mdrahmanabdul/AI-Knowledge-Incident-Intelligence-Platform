package com.akiip.query.adapter.out.rerank;

import com.akiip.query.application.port.out.RerankPort;
import com.akiip.query.application.port.out.RerankUnavailableException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * {@link RerankPort} on Hugging Face Text Embeddings Inference (TEI) serving a cross-encoder
 * (BAAI/bge-reranker-base). One HTTP call per search:
 * <pre>
 *   POST /rerank  {"query": "...", "texts": ["chunk 1", "chunk 2", ...], "raw_scores": false, "truncate": true}
 *   200           [{"index": 1, "score": 0.97}, {"index": 0, "score": 0.02}, ...]     (best first)
 * </pre>
 * raw_scores=false: scores pass through a sigmoid, so they are 0..1 and comparable between searches
 * (needed for the abstention threshold). truncate=true: texts longer than the model's 512 tokens are cut
 * instead of rejected.
 *
 * <p>Failure handling: every problem (not running, timeout, HTTP error, odd response) becomes a
 * {@link RerankUnavailableException} and search keeps the fused order. After a failure the reranker is
 * skipped for {@code cooldown}, so a dead or overloaded reranker does not add its timeout to every search.
 */
@Component
class TeiRerankAdapter implements RerankPort {

    private final RerankProperties properties;
    private final RestClient client;
    private final Clock clock;
    private volatile Instant skipUntil = Instant.MIN;
    private volatile String lastFailure = "";

    @Autowired
    TeiRerankAdapter(RerankProperties properties) {
        this(properties, Clock.systemUTC());
    }

    TeiRerankAdapter(RerankProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.timeout());
        this.client = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    @Override
    public boolean enabled() {
        return properties.enabled();
    }

    @Override
    public List<Double> score(String query, List<String> texts) {
        if (!properties.enabled()) {
            throw new RerankUnavailableException("Reranker is disabled (akiip.rerank.enabled=false).");
        }
        if (texts.isEmpty()) {
            return List.of();
        }
        Instant now = clock.instant();
        if (now.isBefore(skipUntil)) {
            throw new RerankUnavailableException("Reranker skipped for " + Duration.between(now, skipUntil).toSeconds()
                    + " more seconds after a recent failure (" + lastFailure + ").");
        }
        try {
            List<Double> scores = call(query, texts);
            skipUntil = Instant.MIN;
            return scores;
        } catch (RestClientException | IllegalStateException e) {
            lastFailure = describe(e);
            skipUntil = clock.instant().plus(properties.cooldown());
            throw new RerankUnavailableException("Reranker unavailable: " + lastFailure, e);
        }
    }

    private List<Double> call(String query, List<String> texts) {
        List<String> inputs = texts.stream().map(this::shorten).toList();
        List<Map<String, Object>> items = client.post()
                .uri("/rerank")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("query", query, "texts", inputs, "raw_scores", false, "truncate", true))
                .retrieve()
                .body(new ParameterizedTypeReference<List<Map<String, Object>>>() {
                });
        if (items == null || items.size() != texts.size()) {
            throw new IllegalStateException("expected " + texts.size() + " scores, got "
                    + (items == null ? "none" : items.size()));
        }
        Double[] scores = new Double[texts.size()];
        for (Map<String, Object> item : items) {
            if (!(item.get("index") instanceof Number index) || !(item.get("score") instanceof Number score)) {
                throw new IllegalStateException("unexpected response item " + item);
            }
            int i = index.intValue();
            if (i < 0 || i >= scores.length || scores[i] != null) {
                throw new IllegalStateException("invalid or repeated index " + i);
            }
            scores[i] = score.doubleValue();
        }
        return new ArrayList<>(Arrays.asList(scores));
    }

    private String shorten(String text) {
        return text.length() <= properties.maxChars() ? text : text.substring(0, properties.maxChars());
    }

    /** A short, human-readable reason (it is shown in the API response as rerankFallback). */
    private String describe(Exception e) {
        if (e instanceof RestClientResponseException response) {
            return "HTTP " + response.getStatusCode().value() + " from " + properties.baseUrl();
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpConnectTimeoutException || cause instanceof ConnectException) {
                return "not reachable at " + properties.baseUrl() + " (is the reranker container running?)";
            }
            if (cause instanceof HttpTimeoutException) {
                return "no answer within " + properties.timeout().toMillis() + " ms";
            }
        }
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
