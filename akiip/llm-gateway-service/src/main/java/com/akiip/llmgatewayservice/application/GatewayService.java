package com.akiip.llmgatewayservice.application;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.commons.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The LLM gateway (Day 20). For every request:
 * <pre>
 *  purpose -> route (model, fallback, limits, cacheable)
 *          -> quota check: tenant and user daily token budgets (429 when used up)
 *          -> redact PII in the messages (defence in depth: callers already redact)
 *          -> cache lookup (cacheable routes, temperature &lt;= 0.2 only: same prompt, same answer)
 *          -> model call with retries -> fallback model -> 503 if all fail
 *          -> usage row (tokens, latency, status) -> cache write
 * </pre>
 */
@Service
public class GatewayService {

    private static final Logger log = LoggerFactory.getLogger(GatewayService.class);
    static final double MAX_CACHEABLE_TEMPERATURE = 0.2;

    private final ModelClient models;
    private final UsagePort usage;
    private final CachePort cache;
    private final PiiRedactor redactor;
    private final GatewayProperties properties;
    private final Clock clock;

    public GatewayService(ModelClient models, UsagePort usage, CachePort cache, PiiRedactor redactor,
                          GatewayProperties properties, Clock clock) {
        this.models = models;
        this.usage = usage;
        this.cache = cache;
        this.redactor = redactor;
        this.properties = properties;
        this.clock = clock;
    }

    public GenerateResult generate(CurrentUser user, GenerateRequest request) {
        return run(user, request, null);
    }

    public GenerateResult stream(CurrentUser user, GenerateRequest request, Consumer<String> onToken) {
        return run(user, request, onToken);
    }

    private GenerateResult run(CurrentUser user, GenerateRequest request, Consumer<String> onToken) {
        long start = System.nanoTime();
        validate(request);
        Map.Entry<String, GatewayProperties.Route> named = properties.routeFor(request.purpose());
        GatewayProperties.Route route = named.getValue();
        String purpose = request.purpose().strip();
        checkQuota(user);

        List<GenerateRequest.Message> messages = properties.redactPrompts()
                ? request.messages().stream().map(m -> new GenerateRequest.Message(m.role(), redactor.redact(m.content()).text())).toList()
                : request.messages();
        double temperature = request.temperature() == null ? route.temperature() : request.temperature();
        int maxTokens = request.maxTokens() == null ? route.maxTokens() : Math.min(request.maxTokens(), route.maxTokens());
        String system = request.system() == null ? null
                : route.disableThinking() ? request.system() + " /no_think" : request.system();

        // 1. cache
        String key = null;
        if (route.cacheable() && temperature <= MAX_CACHEABLE_TEMPERATURE) {
            key = cacheKey(user, route.model(), system, messages, temperature, maxTokens);
            Optional<ModelClient.ModelResponse> hit = cache.find(key);
            if (hit.isPresent()) {
                ModelClient.ModelResponse cached = hit.get();
                if (onToken != null) {
                    onToken.accept(cached.text());
                }
                long latency = millisSince(start);
                usage.record(new UsagePort.Usage(user.tenantId(), user.subject(), purpose, cached.model(),
                        n(cached.promptTokens()), n(cached.completionTokens()), true, "CACHED", null, latency));
                return new GenerateResult(cached.text(), cached.model(), cached.promptTokens(), cached.completionTokens(),
                        true, named.getKey(), false, latency);
            }
        }

        // 2. model, retries, fallback
        ModelClient.ModelCall call = new ModelClient.ModelCall(route.model(), system, messages, temperature, maxTokens);
        ModelClient.ModelResponse response = null;
        RuntimeException failure = null;
        boolean fallbackUsed = false;
        for (int attempt = 0; attempt <= properties.retries() && response == null; attempt++) {
            try {
                response = invoke(call, onToken);
            } catch (RuntimeException e) {
                failure = e;
                log.warn("Model {} failed (attempt {}): {}", route.model(), attempt + 1, e.toString());
            }
        }
        if (response == null && route.fallbackModel() != null && !route.fallbackModel().isBlank()) {
            try {
                response = invoke(new ModelClient.ModelCall(route.fallbackModel(), system, messages, temperature, maxTokens),
                        onToken);
                fallbackUsed = true;
            } catch (RuntimeException e) {
                failure = e;
                log.warn("Fallback model {} failed: {}", route.fallbackModel(), e.toString());
            }
        }
        long latency = millisSince(start);
        if (response == null) {
            usage.record(new UsagePort.Usage(user.tenantId(), user.subject(), purpose, route.model(), 0, 0, false,
                    "ERROR", failure == null ? "unknown" : shorten(failure.toString()), latency));
            throw new ModelUnavailableException("The model '" + route.model() + "' is not reachable or failed"
                    + (route.fallbackModel() == null ? "" : ", and so did the fallback '" + route.fallbackModel() + "'")
                    + ": " + (failure == null ? "unknown error" : failure.getMessage()), failure);
        }

        // 3. account, cache
        int promptTokens = response.promptTokens() != null ? response.promptTokens() : estimate(system, messages);
        int completionTokens = response.completionTokens() != null ? response.completionTokens()
                : (response.text().length() + 3) / 4;
        usage.record(new UsagePort.Usage(user.tenantId(), user.subject(), purpose, response.model(), promptTokens,
                completionTokens, false, fallbackUsed ? "FALLBACK" : "OK", null, latency));
        if (key != null && !fallbackUsed) {
            cache.put(key, user.tenantId(), new ModelClient.ModelResponse(response.text(), response.model(), promptTokens,
                    completionTokens), properties.cacheTtl());
        }
        return new GenerateResult(response.text(), response.model(), promptTokens, completionTokens, false,
                named.getKey(), fallbackUsed, latency);
    }

    /** Today's usage and limits of the caller (GET /internal/v1/usage/me). */
    public Map<String, Object> usageToday(CurrentUser user) {
        UsagePort.Totals totals = usage.tokensSince(user.tenantId(), user.subject(), startOfDay());
        return Map.of("tenantTokens", totals.tenantTokens(), "tenantDailyLimit", properties.tenantDailyTokens(),
                "userTokens", totals.userTokens(), "userDailyLimit", properties.userDailyTokens(),
                "resetsAt", startOfDay().plus(Duration.ofDays(1)).toString());
    }

    private ModelClient.ModelResponse invoke(ModelClient.ModelCall call, Consumer<String> onToken) {
        return onToken == null ? models.call(call) : models.stream(call, onToken);
    }

    private void checkQuota(CurrentUser user) {
        UsagePort.Totals totals = usage.tokensSince(user.tenantId(), user.subject(), startOfDay());
        Duration untilReset = Duration.between(Instant.now(clock), startOfDay().plus(Duration.ofDays(1)));
        if (totals.tenantTokens() >= properties.tenantDailyTokens()) {
            throw new QuotaExceededException("Your organisation has used its daily LLM budget of "
                    + properties.tenantDailyTokens() + " tokens. It resets at midnight UTC.", untilReset);
        }
        if (totals.userTokens() >= properties.userDailyTokens()) {
            throw new QuotaExceededException("You have used your daily LLM budget of " + properties.userDailyTokens()
                    + " tokens. It resets at midnight UTC.", untilReset);
        }
    }

    private Instant startOfDay() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC)).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private void validate(GenerateRequest request) {
        if (request.purpose() == null || request.purpose().isBlank()) {
            throw new IllegalArgumentException("'purpose' is required (ANSWER, REWRITE, BRIEFING, ...).");
        }
        if (request.messages() == null || request.messages().isEmpty()) {
            throw new IllegalArgumentException("'messages' must contain at least one message.");
        }
        int chars = request.system() == null ? 0 : request.system().length();
        for (GenerateRequest.Message m : request.messages()) {
            if (m.role() == null || !(m.role().equalsIgnoreCase("USER") || m.role().equalsIgnoreCase("ASSISTANT"))) {
                throw new IllegalArgumentException("Message role must be USER or ASSISTANT.");
            }
            chars += m.content() == null ? 0 : m.content().length();
        }
        if (chars > properties.maxPromptChars()) {
            throw new IllegalArgumentException("The prompt has " + chars + " characters; the limit is "
                    + properties.maxPromptChars() + ".");
        }
        if (request.temperature() != null && (request.temperature() < 0 || request.temperature() > 2)) {
            throw new IllegalArgumentException("'temperature' must be between 0 and 2.");
        }
    }

    static String cacheKey(CurrentUser user, String model, String system, List<GenerateRequest.Message> messages,
                           double temperature, int maxTokens) {
        StringBuilder text = new StringBuilder().append(user.tenantId()).append('\u0000').append(model).append('\u0000')
                .append(system).append('\u0000').append(temperature).append('\u0000').append(maxTokens);
        for (GenerateRequest.Message m : messages) {
            text.append('\u0000').append(m.role().toUpperCase()).append('\u0001').append(m.content());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int estimate(String system, List<GenerateRequest.Message> messages) {
        int chars = system == null ? 0 : system.length();
        for (GenerateRequest.Message m : messages) {
            chars += m.content() == null ? 0 : m.content().length();
        }
        return (chars + 3) / 4;
    }

    private static int n(Integer value) {
        return value == null ? 0 : value;
    }

    private static String shorten(String text) {
        return text.length() <= 500 ? text : text.substring(0, 500);
    }

    private static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
