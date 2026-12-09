package com.akiip.llmgatewayservice.application;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.commons.security.CurrentUser;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Routing, quotas, cache, retries and fallback with in-memory fakes. */
class GatewayServiceTest {

    private static final CurrentUser ALICE = new CurrentUser("sub-alice", "alice", null, UUID.randomUUID(), Set.of());

    private final FakeModels models = new FakeModels();
    private final FakeUsage usage = new FakeUsage();
    private final FakeCache cache = new FakeCache();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-09T10:00:00Z"), ZoneOffset.UTC);

    private GatewayService service(long tenantDaily, long userDaily, int retries) {
        GatewayProperties properties = new GatewayProperties(Map.of(
                "ANSWER", new GatewayProperties.Route("qwen3:4b", "llama3.2:3b", 0.1, 800, false, true),
                "REWRITE", new GatewayProperties.Route("qwen3:1.7b", null, 0.0, 150, true, true)),
                new GatewayProperties.Route("qwen3:4b", null, 0.2, 1000, false, false),
                tenantDaily, userDaily, Duration.ofHours(24), 200_000, retries, true);
        return new GatewayService(models, usage, cache, new PiiRedactor("unit-test-key-0123456789"), properties, clock);
    }

    private static GenerateRequest request(String purpose, String text) {
        return new GenerateRequest(purpose, "Rules", List.of(new GenerateRequest.Message("USER", text)), null, 5000);
    }

    @Test
    void routeDecidesModelAndLimits_andUsageIsRecorded() {
        GenerateResult result = service(1_000_000, 100_000, 1).generate(ALICE, request("answer", "hello"));

        assertThat(result.route()).isEqualTo("ANSWER");
        assertThat(models.calls.getFirst().model()).isEqualTo("qwen3:4b");
        assertThat(models.calls.getFirst().maxTokens()).isEqualTo(800);          // capped by the route
        assertThat(models.calls.getFirst().temperature()).isEqualTo(0.1);
        assertThat(models.calls.getFirst().system()).isEqualTo("Rules /no_think");
        assertThat(usage.rows).singleElement().satisfies(u -> {
            assertThat(u.status()).isEqualTo("OK");
            assertThat(u.purpose()).isEqualTo("answer");
            assertThat(u.promptTokens()).isEqualTo(100);
        });
    }

    @Test
    void unknownPurpose_usesTheDefaultRoute() {
        GenerateResult result = service(1_000_000, 100_000, 1).generate(ALICE, request("SUMMARY", "hello"));
        assertThat(result.route()).isEqualTo("DEFAULT");
        assertThat(models.calls.getFirst().system()).isEqualTo("Rules");   // default route keeps thinking on
    }

    @Test
    void cacheableRoute_secondIdenticalRequestComesFromTheCache() {
        GatewayService gateway = service(1_000_000, 100_000, 1);
        gateway.generate(ALICE, request("REWRITE", "what about it?"));
        GenerateResult second = gateway.generate(ALICE, request("REWRITE", "what about it?"));

        assertThat(second.cached()).isTrue();
        assertThat(models.calls).hasSize(1);
        assertThat(usage.rows).extracting(UsagePort.Usage::status).containsExactly("OK", "CACHED");
    }

    @Test
    void sameRequestOfAnotherTenant_isNotServedFromTheCache() {
        GatewayService gateway = service(1_000_000, 100_000, 1);
        gateway.generate(ALICE, request("REWRITE", "what about it?"));
        CurrentUser otherTenant = new CurrentUser("sub-x", "x", null, UUID.randomUUID(), Set.of());
        assertThat(gateway.generate(otherTenant, request("REWRITE", "what about it?")).cached()).isFalse();
    }

    @Test
    void quotaUsedUp_is429_beforeTheModelIsCalled() {
        usage.used = new UsagePort.Totals(10, 500);
        assertThatThrownBy(() -> service(1_000_000, 500, 1).generate(ALICE, request("ANSWER", "hi")))
                .isInstanceOf(QuotaExceededException.class)
                .hasMessageContaining("You have used your daily LLM budget")
                .satisfies(e -> assertThat(((QuotaExceededException) e).retryAfter()).isEqualTo(Duration.ofHours(14)));
        assertThat(models.calls).isEmpty();
    }

    @Test
    void failingModel_isRetried_thenTheFallbackAnswers() {
        models.failing.add("qwen3:4b");
        GenerateResult result = service(1_000_000, 100_000, 1).generate(ALICE, request("ANSWER", "hi"));

        assertThat(result.fallbackUsed()).isTrue();
        assertThat(models.calls).extracting(ModelClient.ModelCall::model).containsExactly("qwen3:4b", "qwen3:4b", "llama3.2:3b");
        assertThat(usage.rows.getLast().status()).isEqualTo("FALLBACK");
    }

    @Test
    void everythingFails_is503_andLogged() {
        models.failing.add("qwen3:4b");
        models.failing.add("llama3.2:3b");
        assertThatThrownBy(() -> service(1_000_000, 100_000, 0).generate(ALICE, request("ANSWER", "hi")))
                .isInstanceOf(ModelUnavailableException.class);
        assertThat(usage.rows.getLast().status()).isEqualTo("ERROR");
    }

    @Test
    void personalDataInPrompts_isRedactedBeforeItLeaves() {
        service(1_000_000, 100_000, 1).generate(ALICE, request("ANSWER", "card 4111 1111 1111 1111 failed"));
        assertThat(models.calls.getFirst().messages().getFirst().content()).doesNotContain("4111 1111 1111 1111")
                .contains("<CARD:");
    }

    @Test
    void streaming_passesTokensThrough() {
        List<String> tokens = new ArrayList<>();
        service(1_000_000, 100_000, 1).stream(ALICE, request("ANSWER", "hi"), tokens::add);
        assertThat(String.join("", tokens)).isEqualTo("answer from qwen3:4b");
    }

    @Test
    void invalidRequests_areRejected() {
        GatewayService gateway = service(1_000_000, 100_000, 1);
        assertThatThrownBy(() -> gateway.generate(ALICE, new GenerateRequest(null, null, List.of(), null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gateway.generate(ALICE, new GenerateRequest("ANSWER", null,
                List.of(new GenerateRequest.Message("SYSTEM", "x")), null, null)))
                .hasMessageContaining("USER or ASSISTANT");
    }

    static class FakeModels implements ModelClient {
        final List<ModelCall> calls = new ArrayList<>();
        final List<String> failing = new ArrayList<>();

        @Override
        public ModelResponse call(ModelCall call) {
            calls.add(call);
            if (failing.contains(call.model())) {
                throw new IllegalStateException("Connection refused");
            }
            return new ModelResponse("answer from " + call.model(), call.model(), 100, 10);
        }

        @Override
        public ModelResponse stream(ModelCall call, Consumer<String> onToken) {
            ModelResponse response = call(call);
            for (String piece : response.text().split("(?<= )")) {
                onToken.accept(piece);
            }
            return response;
        }
    }

    static class FakeUsage implements UsagePort {
        final List<Usage> rows = new ArrayList<>();
        Totals used = new Totals(0, 0);

        @Override
        public void record(Usage usage) {
            rows.add(usage);
        }

        @Override
        public Totals tokensSince(UUID tenantId, String userSubject, Instant since) {
            return used;
        }
    }

    static class FakeCache implements CachePort {
        final Map<String, ModelClient.ModelResponse> entries = new HashMap<>();

        @Override
        public Optional<ModelClient.ModelResponse> find(String key) {
            return Optional.ofNullable(entries.get(key));
        }

        @Override
        public void put(String key, UUID tenantId, ModelClient.ModelResponse response, Duration ttl) {
            entries.put(key, response);
        }

        @Override
        public int removeExpired() {
            return 0;
        }
    }
}
