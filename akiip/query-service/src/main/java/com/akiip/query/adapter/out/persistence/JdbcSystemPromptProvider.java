package com.akiip.query.adapter.out.persistence;

import com.akiip.query.application.answer.PromptBuilder;
import com.akiip.query.application.answer.SystemPromptProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Day 26: the tenant's active ANSWER_SYSTEM prompt from prompt_template (managed in admin-service), cached for a
 * minute. No active prompt, or the table can't be read: the built-in {@link PromptBuilder#DEFAULT_SYSTEM_PROMPT}.
 */
@Component
class JdbcSystemPromptProvider implements SystemPromptProvider {

    private static final Logger log = LoggerFactory.getLogger(JdbcSystemPromptProvider.class);
    static final Duration CACHE = Duration.ofMinutes(1);

    private record Cached(String prompt, Instant loadedAt) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

    JdbcSystemPromptProvider(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String systemPrompt(UUID tenantId) {
        Cached cached = cache.get(tenantId);
        if (cached != null && cached.loadedAt().plus(CACHE).isAfter(Instant.now())) {
            return cached.prompt();
        }
        String prompt = PromptBuilder.DEFAULT_SYSTEM_PROMPT;
        try {
            prompt = jdbc.queryForList("""
                    SELECT content FROM prompt_template WHERE tenant_id = :t AND name = 'ANSWER_SYSTEM' AND active""",
                    new MapSqlParameterSource("t", tenantId), String.class)
                    .stream().findFirst().orElse(PromptBuilder.DEFAULT_SYSTEM_PROMPT);
        } catch (RuntimeException e) {
            log.warn("Could not read the tenant's prompt, using the built-in one: {}", e.toString());
        }
        cache.put(tenantId, new Cached(prompt, Instant.now()));
        return prompt;
    }
}
