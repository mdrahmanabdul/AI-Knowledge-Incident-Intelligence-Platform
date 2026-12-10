package com.akiip.llmgatewayservice.adapter.out.persistence;

import com.akiip.llmgatewayservice.application.UsagePort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** {@link UsagePort} on the llm_usage table (migration V8). */
@Repository
class JdbcUsageAdapter implements UsagePort {

    private final NamedParameterJdbcTemplate jdbc;
    private final MeterRegistry meters;

    JdbcUsageAdapter(NamedParameterJdbcTemplate jdbc, ObjectProvider<MeterRegistry> meters) {
        this.jdbc = jdbc;
        this.meters = meters.getIfAvailable(SimpleMeterRegistry::new);
    }

    @Override
    public void record(Usage u) {
        jdbc.update("""
                INSERT INTO llm_usage (tenant_id, user_subject, purpose, model, prompt_tokens, completion_tokens,
                                       cached, status, error, latency_ms)
                VALUES (:tenantId, :subject, :purpose, :model, :prompt, :completion, :cached, :status, :error, :latency)
                """, new MapSqlParameterSource()
                .addValue("tenantId", u.tenantId()).addValue("subject", u.userSubject()).addValue("purpose", u.purpose())
                .addValue("model", u.model()).addValue("prompt", u.promptTokens()).addValue("completion", u.completionTokens())
                .addValue("cached", u.cached()).addValue("status", u.status()).addValue("error", u.error())
                .addValue("latency", (int) Math.min(u.latencyMs(), Integer.MAX_VALUE)));

        // Day 30: Prometheus view of the same row (per purpose and model; users are not a tag: unbounded)
        String model = u.model() == null ? "none" : u.model();
        String purpose = u.purpose() == null ? "none" : u.purpose();
        String status = u.status() == null ? "none" : u.status();
        Counter.builder("akiip.llm.requests").tag("purpose", purpose).tag("model", model).tag("status", status)
                .register(meters).increment();
        Counter.builder("akiip.llm.tokens").tag("purpose", purpose).tag("model", model).tag("kind", "prompt")
                .register(meters).increment(u.promptTokens());
        Counter.builder("akiip.llm.tokens").tag("purpose", purpose).tag("model", model).tag("kind", "completion")
                .register(meters).increment(u.completionTokens());
        if (!u.cached()) {
            Timer.builder("akiip.llm.latency").tag("purpose", purpose).tag("model", model).publishPercentileHistogram()
                    .register(meters).record(Duration.ofMillis(u.latencyMs()));
        }
    }

    @Override
    public Totals tokensSince(UUID tenantId, String userSubject, Instant since) {
        return jdbc.queryForObject("""
                SELECT COALESCE(sum(prompt_tokens + completion_tokens), 0) AS tenant_tokens,
                       COALESCE(sum(prompt_tokens + completion_tokens) FILTER (WHERE user_subject = :subject), 0) AS user_tokens
                FROM llm_usage
                WHERE tenant_id = :tenantId AND created_at >= :since AND NOT cached
                """, new MapSqlParameterSource("tenantId", tenantId).addValue("subject", userSubject)
                        .addValue("since", Timestamp.from(since)),
                (rs, row) -> new Totals(rs.getLong("tenant_tokens"), rs.getLong("user_tokens")));
    }
}
