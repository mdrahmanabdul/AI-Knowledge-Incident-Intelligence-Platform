package com.akiip.query.adapter.out.rerank;

import com.akiip.query.application.port.out.RerankUnavailableException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The TEI client against a tiny local HTTP server that plays the reranker (JDK built-in server,
 * no Docker): request format, mapping scores back to input order, and every failure mode.
 */
class TeiRerankAdapterTest {

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> lastRequest = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String responseBody = "[]";
    private volatile long delayMillis;
    private final MutableClock clock = new MutableClock();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/rerank", exchange -> {
            calls.incrementAndGet();
            lastRequest.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void scoresComeBackInTheOrderOfTheTexts() {
        // TEI answers best first; index points into the texts we sent
        responseBody = "[{\"index\":2,\"score\":0.97},{\"index\":0,\"score\":0.40},{\"index\":1,\"score\":0.01}]";

        List<Double> scores = adapter(Duration.ofSeconds(2)).score("payment timeout", List.of("t0", "t1", "t2"));

        assertThat(scores).containsExactly(0.40, 0.01, 0.97);
        assertThat(lastRequest.get())
                .contains("\"query\":\"payment timeout\"", "\"texts\":[\"t0\",\"t1\",\"t2\"]",
                        "\"truncate\":true", "\"raw_scores\":false");
    }

    @Test
    void longTexts_areShortenedBeforeSending() {
        responseBody = "[{\"index\":0,\"score\":0.5}]";

        adapter(Duration.ofSeconds(2)).score("q", List.of("x".repeat(5000)));

        assertThat(lastRequest.get()).contains("x".repeat(100)).doesNotContain("x".repeat(101));
    }

    @Test
    void httpError_isUnavailable_andTheRerankerIsSkippedDuringTheCooldown() {
        status = 500;
        responseBody = "{\"error\":\"model overloaded\"}";
        TeiRerankAdapter adapter = adapter(Duration.ofSeconds(2));

        assertThatThrownBy(() -> adapter.score("q", List.of("a")))
                .isInstanceOf(RerankUnavailableException.class).hasMessageContaining("HTTP 500");
        assertThatThrownBy(() -> adapter.score("q", List.of("a")))
                .isInstanceOf(RerankUnavailableException.class).hasMessageContaining("skipped");
        assertThat(calls).hasValue(1);                     // second search did not wait for it

        clock.advance(Duration.ofSeconds(31));             // cooldown (30 s) over: tries again
        status = 200;
        responseBody = "[{\"index\":0,\"score\":0.8}]";
        assertThat(adapter.score("q", List.of("a"))).containsExactly(0.8);
        assertThat(calls).hasValue(2);
    }

    @Test
    void slowReranker_timesOut() {
        delayMillis = 1500;
        responseBody = "[{\"index\":0,\"score\":0.8}]";

        assertThatThrownBy(() -> adapter(Duration.ofMillis(300)).score("q", List.of("a")))
                .isInstanceOf(RerankUnavailableException.class)
                .hasMessageContaining("no answer within 300 ms");
    }

    @Test
    void rerankerNotRunning_isUnavailable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        TeiRerankAdapter adapter = new TeiRerankAdapter(
                properties("http://127.0.0.1:" + closedPort, true, Duration.ofSeconds(2)), clock);

        assertThatThrownBy(() -> adapter.score("q", List.of("a")))
                .isInstanceOf(RerankUnavailableException.class)
                .hasMessageContaining("not reachable");
    }

    @Test
    void oddResponses_areUnavailable() {
        TeiRerankAdapter adapter = adapter(Duration.ofSeconds(2));

        responseBody = "[{\"index\":0,\"score\":0.8}]";                                 // 1 score for 2 texts
        assertThatThrownBy(() -> adapter.score("q", List.of("a", "b"))).isInstanceOf(RerankUnavailableException.class);

        clock.advance(Duration.ofMinutes(1));
        responseBody = "[{\"index\":0,\"score\":0.8},{\"index\":0,\"score\":0.7}]";    // index repeated
        assertThatThrownBy(() -> adapter.score("q", List.of("a", "b"))).isInstanceOf(RerankUnavailableException.class);
    }

    @Test
    void disabled_neverCallsTheServer() {
        TeiRerankAdapter adapter = new TeiRerankAdapter(properties(baseUrl(), false, Duration.ofSeconds(2)), clock);

        assertThat(adapter.enabled()).isFalse();
        assertThatThrownBy(() -> adapter.score("q", List.of("a"))).hasMessageContaining("disabled");
        assertThat(calls).hasValue(0);
    }

    private TeiRerankAdapter adapter(Duration timeout) {
        return new TeiRerankAdapter(properties(baseUrl(), true, timeout), clock);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static RerankProperties properties(String baseUrl, boolean enabled, Duration timeout) {
        return new RerankProperties(enabled, baseUrl, timeout, Duration.ofSeconds(1), 100, Duration.ofSeconds(30));
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-08T10:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
