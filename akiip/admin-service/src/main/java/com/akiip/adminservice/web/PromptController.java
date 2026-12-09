package com.akiip.adminservice.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.commons.web.ResourceNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Versioned prompt templates (Day 26). Every save is a new version; activating one deactivates the others.
 * query-service picks up the active ANSWER_SYSTEM prompt within a minute; with none active it uses its built-in
 * prompt. Deactivate all versions to go back to the built-in one.
 * <pre>
 * GET  /api/v1/admin/prompts?name=ANSWER_SYSTEM
 * POST /api/v1/admin/prompts                {"name": "ANSWER_SYSTEM", "content": "...", "note": "why"}
 * POST /api/v1/admin/prompts/{id}/activate
 * POST /api/v1/admin/prompts/deactivate?name=ANSWER_SYSTEM   back to the built-in prompt
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/admin/prompts")
@PreAuthorize("hasAuthority('GROUP_platform-admins')")
class PromptController {

    static final Set<String> NAMES = Set.of("ANSWER_SYSTEM");
    /** Rules the answer flow relies on: without them citations and abstaining stop working. */
    static final List<String> REQUIRED_PHRASES = List.of("NOT_FOUND", "[1]");

    private final NamedParameterJdbcTemplate jdbc;

    PromptController(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    List<Map<String, Object>> list(CurrentUser user, @RequestParam(defaultValue = "ANSWER_SYSTEM") String name) {
        return jdbc.queryForList("""
                SELECT id, name, version, content, note, active, created_by, created_at FROM prompt_template
                WHERE tenant_id = :t AND name = :name ORDER BY version DESC""",
                new MapSqlParameterSource("t", user.tenantId()).addValue("name", name));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    Map<String, Object> create(CurrentUser user, @RequestBody PromptRequest request) {
        String name = request.name() == null ? "ANSWER_SYSTEM" : request.name().strip();
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown prompt name '" + name + "'. Allowed: " + NAMES);
        }
        if (request.content() == null || request.content().isBlank() || request.content().length() > 8000) {
            throw new IllegalArgumentException("'content' is required (at most 8000 characters).");
        }
        for (String phrase : REQUIRED_PHRASES) {
            if (!request.content().contains(phrase)) {
                throw new IllegalArgumentException("The prompt must keep the rule containing '" + phrase
                        + "': citations [n] and the NOT_FOUND answer are how AKIIP checks and abstains.");
            }
        }
        MapSqlParameterSource p = new MapSqlParameterSource("t", user.tenantId()).addValue("name", name);
        Integer version = jdbc.queryForObject(
                "SELECT COALESCE(max(version), 0) + 1 FROM prompt_template WHERE tenant_id = :t AND name = :name", p, Integer.class);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO prompt_template (id, tenant_id, name, version, content, note, active, created_by)
                VALUES (:id, :t, :name, :version, :content, :note, FALSE, :by)""",
                p.addValue("id", id).addValue("version", version).addValue("content", request.content().strip())
                        .addValue("note", request.note()).addValue("by", user.username()));
        return Map.of("id", id, "name", name, "version", version, "active", false);
    }

    @PostMapping("/{id}/activate")
    @Transactional
    Map<String, Object> activate(CurrentUser user, @PathVariable UUID id) {
        MapSqlParameterSource p = new MapSqlParameterSource("t", user.tenantId()).addValue("id", id);
        List<String> names = jdbc.queryForList("SELECT name FROM prompt_template WHERE tenant_id = :t AND id = :id", p, String.class);
        if (names.isEmpty()) {
            throw new ResourceNotFoundException("Prompt", id);
        }
        jdbc.update("UPDATE prompt_template SET active = FALSE WHERE tenant_id = :t AND name = :name AND active",
                p.addValue("name", names.getFirst()));
        jdbc.update("UPDATE prompt_template SET active = TRUE WHERE tenant_id = :t AND id = :id", p);
        return Map.of("id", id, "name", names.getFirst(), "active", true);
    }

    @PostMapping("/deactivate")
    Map<String, Object> deactivate(CurrentUser user, @RequestParam(defaultValue = "ANSWER_SYSTEM") String name) {
        int changed = jdbc.update("UPDATE prompt_template SET active = FALSE WHERE tenant_id = :t AND name = :name AND active",
                new MapSqlParameterSource("t", user.tenantId()).addValue("name", name));
        return Map.of("name", name, "deactivated", changed, "using", "built-in prompt");
    }

    public record PromptRequest(String name, String content, String note) {
    }
}
