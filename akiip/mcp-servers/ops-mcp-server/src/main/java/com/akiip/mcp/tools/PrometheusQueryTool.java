package com.akiip.mcp.tools;

import com.akiip.commons.security.CurrentUser;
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
import java.util.Locale;
import java.util.Map;

/**
 * prometheus.query (read-only): an instant PromQL query. With akiip.mcp.prometheus-url set it asks that Prometheus;
 * without it, it answers with demo values for the metrics of the sample corpus (marked "source: demo data").
 */
@Component
class PrometheusQueryTool implements McpTool {

    private final String prometheusUrl;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    PrometheusQueryTool(@Value("${akiip.mcp.prometheus-url:}") String prometheusUrl, JsonMapper json) {
        this.prometheusUrl = prometheusUrl;
        this.json = json;
    }

    @Override
    public String name() {
        return "prometheus.query";
    }

    @Override
    public String title() {
        return "Query a metric";
    }

    @Override
    public String description() {
        return "Runs an instant PromQL query, e.g. sum(rate(switch_requests_timeout_total[5m])) / sum(rate(switch_requests_total[5m])).";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return McpTool.schema(Map.of("query", McpTool.string("PromQL expression")), "query");
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public Result call(Map<String, Object> arguments, CurrentUser user) {
        String query = String.valueOf(arguments.get("query"));
        if (prometheusUrl != null && !prometheusUrl.isBlank()) {
            return real(query);
        }
        String q = query.toLowerCase(Locale.ROOT);
        double value;
        String meaning;
        if (q.contains("switch") && q.contains("timeout")) {
            value = 0.034; meaning = "3.4% of UPI switch requests time out (alert threshold 2%)";
        } else if (q.contains("pool_active") || q.contains("pool.active")) {
            value = 196; meaning = "196 of 200 switch connections in use: the pool is nearly exhausted";
        } else if (q.contains("consumergroup_lag") || q.contains("consumer_lag") || q.contains("lag")) {
            value = 62_000; meaning = "ledger-writer is 62,000 messages behind (alert threshold 50,000)";
        } else if (q.contains("redis") && q.contains("memory")) {
            value = 0.87; meaning = "Redis uses 87% of maxmemory (alert threshold 85%)";
        } else if (q.contains("pg_stat_activity") || q.contains("postgres") && q.contains("connection")) {
            value = 0.92; meaning = "PostgreSQL connections at 92% of max_connections";
        } else {
            value = 1; meaning = "demo: no demo value for this metric";
        }
        return Result.ok(query + " = " + value + " (" + meaning + ", demo data)",
                Map.of("query", query, "value", value, "meaning", meaning, "source", "demo data", "at", Instant.now().toString()));
    }

    private Result real(String query) {
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(prometheusUrl + "/api/v1/query?query="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8))).timeout(Duration.ofSeconds(10)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            JsonNode body = json.readTree(response.body());
            if (!"success".equals(body.path("status").asString())) {
                return Result.failed("Prometheus error: " + body.path("error").asString(response.body()));
            }
            JsonNode result = body.path("data").path("result");
            return Result.ok(query + " -> " + result, Map.of("query", query, "result", json.convertValue(result, Object.class),
                    "source", prometheusUrl));
        } catch (Exception e) {
            return Result.failed("Prometheus at " + prometheusUrl + " is not reachable: " + e.getMessage());
        }
    }
}
