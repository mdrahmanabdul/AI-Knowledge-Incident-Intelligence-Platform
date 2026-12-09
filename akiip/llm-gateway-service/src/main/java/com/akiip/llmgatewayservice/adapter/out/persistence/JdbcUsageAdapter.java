package com.akiip.llmgatewayservice.adapter.out.persistence;

import com.akiip.llmgatewayservice.application.UsagePort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/** {@link UsagePort} on the llm_usage table (migration V8). */
@Repository
class JdbcUsageAdapter implements UsagePort {

    private final NamedParameterJdbcTemplate jdbc;

    JdbcUsageAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
