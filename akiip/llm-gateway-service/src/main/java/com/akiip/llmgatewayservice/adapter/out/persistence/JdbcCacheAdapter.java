package com.akiip.llmgatewayservice.adapter.out.persistence;

import com.akiip.llmgatewayservice.application.CachePort;
import com.akiip.llmgatewayservice.application.ModelClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link CachePort} on the llm_cache table (migration V8). PostgreSQL rather than Redis: one less moving part for
 * the MVP, and cache hits are rare enough (identical prompts) that a primary-key lookup is plenty fast.
 */
@Repository
class JdbcCacheAdapter implements CachePort {

    private static final Logger log = LoggerFactory.getLogger(JdbcCacheAdapter.class);

    private final NamedParameterJdbcTemplate jdbc;

    JdbcCacheAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ModelClient.ModelResponse> find(String key) {
        Optional<ModelClient.ModelResponse> found = jdbc.query("""
                UPDATE llm_cache SET hits = hits + 1
                WHERE cache_key = :key AND expires_at > now()
                RETURNING response, model, prompt_tokens, completion_tokens
                """, new MapSqlParameterSource("key", key),
                (rs, row) -> new ModelClient.ModelResponse(rs.getString("response"), rs.getString("model"),
                        (Integer) rs.getObject("prompt_tokens"), (Integer) rs.getObject("completion_tokens")))
                .stream().findFirst();
        return found;
    }

    @Override
    public void put(String key, UUID tenantId, ModelClient.ModelResponse response, Duration ttl) {
        jdbc.update("""
                INSERT INTO llm_cache (cache_key, tenant_id, model, response, prompt_tokens, completion_tokens, expires_at)
                VALUES (:key, :tenantId, :model, :response, :prompt, :completion, :expiresAt)
                ON CONFLICT (cache_key) DO UPDATE SET response = EXCLUDED.response, expires_at = EXCLUDED.expires_at
                """, new MapSqlParameterSource("key", key).addValue("tenantId", tenantId)
                .addValue("model", response.model()).addValue("response", response.text())
                .addValue("prompt", response.promptTokens()).addValue("completion", response.completionTokens())
                .addValue("expiresAt", Timestamp.from(Instant.now().plus(ttl))));
    }

    @Override
    @Scheduled(fixedDelayString = "${akiip.gateway.cache-cleanup-interval:1h}", initialDelayString = "1m")
    public int removeExpired() {
        int removed = jdbc.update("DELETE FROM llm_cache WHERE expires_at <= now()", new MapSqlParameterSource());
        if (removed > 0) {
            log.info("Removed {} expired cached LLM responses", removed);
        }
        return removed;
    }
}
