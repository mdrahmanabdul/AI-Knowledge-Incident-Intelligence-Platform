package com.akiip.adminservice.web;

import com.akiip.commons.security.CurrentUser;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reports for platform admins (Day 26), all for the caller's tenant over the last {@code days}:
 * <pre>
 * GET /api/v1/admin/usage           LLM tokens by day, purpose, model and user; cache hits; errors; estimated cost
 * GET /api/v1/admin/quality         answers: abstain rate and reasons, groundedness, confidence; feedback; search latency
 * GET /api/v1/admin/knowledge-gaps  questions the knowledge base could not answer, grouped: what to document next
 * GET /api/v1/admin/feedback        rated answers with the question, the answer and the reasons
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize("hasAuthority('GROUP_platform-admins')")
class ReportController {

    private final NamedParameterJdbcTemplate jdbc;
    private final AdminProperties properties;

    ReportController(NamedParameterJdbcTemplate jdbc, AdminProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @GetMapping("/usage")
    Map<String, Object> usage(CurrentUser user, @RequestParam(defaultValue = "30") int days) {
        MapSqlParameterSource p = window(user, days);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("totals", jdbc.queryForMap("""
                SELECT count(*) AS requests, COALESCE(sum(prompt_tokens), 0) AS prompt_tokens,
                       COALESCE(sum(completion_tokens), 0) AS completion_tokens,
                       count(*) FILTER (WHERE cached) AS cache_hits, count(*) FILTER (WHERE status = 'ERROR') AS errors,
                       count(*) FILTER (WHERE status = 'FALLBACK') AS fallbacks,
                       round(CAST(percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) AS numeric), 0) AS p95_latency_ms
                FROM llm_usage WHERE tenant_id = :t AND created_at >= :since""", p));
        report.put("byDay", jdbc.queryForList("""
                SELECT to_char(date_trunc('day', created_at), 'YYYY-MM-DD') AS day, count(*) AS requests,
                       sum(prompt_tokens + completion_tokens) AS tokens
                FROM llm_usage WHERE tenant_id = :t AND created_at >= :since GROUP BY 1 ORDER BY 1""", p));
        report.put("byPurpose", jdbc.queryForList("""
                SELECT purpose, count(*) AS requests, sum(prompt_tokens + completion_tokens) AS tokens,
                       round(avg(latency_ms)) AS avg_latency_ms
                FROM llm_usage WHERE tenant_id = :t AND created_at >= :since GROUP BY purpose ORDER BY 3 DESC""", p));
        List<Map<String, Object>> byModel = jdbc.queryForList("""
                SELECT model, count(*) AS requests, sum(prompt_tokens + completion_tokens) FILTER (WHERE NOT cached) AS tokens
                FROM llm_usage WHERE tenant_id = :t AND created_at >= :since GROUP BY model ORDER BY 3 DESC NULLS LAST""", p);
        double cost = 0;
        List<Map<String, Object>> priced = new ArrayList<>();
        for (Map<String, Object> row : byModel) {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            long tokens = row.get("tokens") == null ? 0 : ((Number) row.get("tokens")).longValue();
            double price = properties.pricePerMillionTokens().getOrDefault(String.valueOf(row.get("model")), 0.0);
            double modelCost = tokens / 1_000_000.0 * price;
            copy.put("estimatedCostUsd", Math.round(modelCost * 100) / 100.0);
            cost += modelCost;
            priced.add(copy);
        }
        report.put("byModel", priced);
        report.put("estimatedCostUsd", Math.round(cost * 100) / 100.0);
        report.put("topUsers", jdbc.queryForList("""
                SELECT user_subject, count(*) AS requests, sum(prompt_tokens + completion_tokens) AS tokens
                FROM llm_usage WHERE tenant_id = :t AND created_at >= :since GROUP BY user_subject ORDER BY 3 DESC LIMIT 10""", p));
        return report;
    }

    @GetMapping("/quality")
    Map<String, Object> quality(CurrentUser user, @RequestParam(defaultValue = "30") int days) {
        MapSqlParameterSource p = window(user, days);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("answers", jdbc.queryForMap("""
                SELECT count(*) AS answers,
                       round(CAST(avg(CASE WHEN abstained THEN 1.0 ELSE 0.0 END) AS numeric), 3) AS abstain_rate,
                       round(CAST(avg(groundedness) FILTER (WHERE NOT abstained) AS numeric), 3) AS avg_groundedness,
                       round(CAST(percentile_cont(0.5) WITHIN GROUP (ORDER BY latency_ms) AS numeric), 0) AS p50_latency_ms,
                       round(CAST(percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) AS numeric), 0) AS p95_latency_ms
                FROM message WHERE tenant_id = :t AND role = 'ASSISTANT' AND created_at >= :since""", p));
        report.put("byConfidence", jdbc.queryForList("""
                SELECT confidence, count(*) AS answers FROM message
                WHERE tenant_id = :t AND role = 'ASSISTANT' AND created_at >= :since GROUP BY confidence ORDER BY 2 DESC""", p));
        report.put("abstainReasons", jdbc.queryForList("""
                SELECT abstain_reason AS reason, count(*) AS answers FROM message
                WHERE tenant_id = :t AND role = 'ASSISTANT' AND abstained AND created_at >= :since GROUP BY 1 ORDER BY 2 DESC""", p));
        report.put("feedback", jdbc.queryForMap("""
                SELECT count(*) FILTER (WHERE rating = 'UP') AS up, count(*) FILTER (WHERE rating = 'DOWN') AS down
                FROM message_feedback WHERE tenant_id = :t AND created_at >= :since""", p));
        report.put("feedbackReasons", jdbc.queryForList("""
                SELECT reason, count(*) AS times FROM message_feedback, unnest(reasons) AS reason
                WHERE tenant_id = :t AND created_at >= :since GROUP BY reason ORDER BY 2 DESC""", p));
        report.put("search", jdbc.queryForMap("""
                SELECT count(*) AS searches,
                       round(CAST(avg(CASE WHEN reranked THEN 1.0 ELSE 0.0 END) AS numeric), 3) AS reranked_share,
                       round(CAST(percentile_cont(0.95) WITHIN GROUP (ORDER BY latency_ms) AS numeric), 0) AS p95_latency_ms
                FROM retrieval_log WHERE tenant_id = :t AND created_at >= :since""", p));
        return report;
    }

    /**
     * Searches that found nothing relevant (abstained, or best rerank score below 0.3), grouped by the normalised
     * question, most frequent first. Each group is a document someone should write. Plus answers users disliked.
     */
    @GetMapping("/knowledge-gaps")
    Map<String, Object> knowledgeGaps(CurrentUser user, @RequestParam(defaultValue = "30") int days,
                                      @RequestParam(defaultValue = "20") int limit) {
        MapSqlParameterSource p = window(user, days).addValue("limit", Math.max(1, Math.min(limit, 200)));
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("unanswered", jdbc.queryForList("""
                SELECT normalised AS topic, count(*) AS times, max(created_at) AS last_asked,
                       (array_agg(query_text ORDER BY created_at DESC))[1] AS example,
                       round(CAST(max(top_score) AS numeric), 3) AS best_score
                FROM (SELECT query_text, created_at, top_score,
                             trim(regexp_replace(lower(query_text), '[^a-z0-9<>:_-]+', ' ', 'g')) AS normalised
                      FROM retrieval_log
                      WHERE tenant_id = :t AND created_at >= :since AND (abstained OR top_score < 0.3)) gaps
                GROUP BY normalised ORDER BY times DESC, last_asked DESC LIMIT :limit""", p));
        report.put("disliked", jdbc.queryForList("""
                SELECT a.standalone_question AS question, array_to_string(f.reasons, ', ') AS reasons, f.comment, f.created_at
                FROM message_feedback f JOIN message a ON a.id = f.message_id
                WHERE f.tenant_id = :t AND f.created_at >= :since AND f.rating = 'DOWN'
                ORDER BY f.created_at DESC LIMIT :limit""", p));
        return report;
    }

    @GetMapping("/feedback")
    List<Map<String, Object>> feedback(CurrentUser user, @RequestParam(defaultValue = "30") int days,
                                       @RequestParam(required = false) String rating,
                                       @RequestParam(defaultValue = "50") int limit) {
        MapSqlParameterSource p = window(user, days).addValue("limit", Math.max(1, Math.min(limit, 200)))
                .addValue("rating", rating == null || rating.isBlank() ? null : rating.strip().toUpperCase(Locale.ROOT));
        return jdbc.queryForList("""
                SELECT f.created_at, f.rating, array_to_string(f.reasons, ', ') AS reasons, f.comment, f.user_subject, a.standalone_question AS question,
                       left(a.content, 600) AS answer, a.confidence, a.groundedness, a.id AS message_id
                FROM message_feedback f JOIN message a ON a.id = f.message_id
                WHERE f.tenant_id = :t AND f.created_at >= :since AND (CAST(:rating AS TEXT) IS NULL OR f.rating = :rating)
                ORDER BY f.created_at DESC LIMIT :limit""", p);
    }

    private static MapSqlParameterSource window(CurrentUser user, int days) {
        return new MapSqlParameterSource("t", user.tenantId())
                .addValue("since", Timestamp.from(Instant.now().minus(Duration.ofDays(Math.max(1, Math.min(days, 3650))))));
    }
}
