package com.akiip.toolexecutionservice.adapter.out.persistence;

import com.akiip.toolexecutionservice.application.Action;
import com.akiip.toolexecutionservice.application.Tool;
import com.akiip.toolexecutionservice.application.ToolStore;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** {@link ToolStore} on PostgreSQL (tables tool and tool_action, migration V10). */
@Repository
class JdbcToolStore implements ToolStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    JdbcToolStore(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public List<Tool> tools(UUID tenantId) {
        return jdbc.query("SELECT * FROM tool WHERE tenant_id = :t ORDER BY risk_tier, name",
                new MapSqlParameterSource("t", tenantId), this::tool);
    }

    @Override
    public Optional<Tool> tool(UUID tenantId, String name) {
        return jdbc.query("SELECT * FROM tool WHERE tenant_id = :t AND name = :n",
                new MapSqlParameterSource("t", tenantId).addValue("n", name), this::tool).stream().findFirst();
    }

    /** Admin-managed columns (risk_tier, enabled, allowed_groups, approver_groups) are only set on insert. */
    @Override
    public void upsertFromServer(Tool t) {
        jdbc.update("""
                INSERT INTO tool (id, tenant_id, name, server_url, title, description, input_schema, read_only, destructive,
                                  risk_tier, enabled, allowed_groups, approver_groups, synced_at)
                VALUES (:id, :tenantId, :name, :server, :title, :description, CAST(:schema AS jsonb), :readOnly, :destructive,
                        :tier, :enabled, CAST(:allowed AS TEXT[]), CAST(:approvers AS TEXT[]), :syncedAt)
                ON CONFLICT (tenant_id, name) DO UPDATE SET server_url = EXCLUDED.server_url, title = EXCLUDED.title,
                    description = EXCLUDED.description, input_schema = EXCLUDED.input_schema,
                    read_only = EXCLUDED.read_only, destructive = EXCLUDED.destructive, synced_at = EXCLUDED.synced_at,
                    updated_at = now()
                """, new MapSqlParameterSource("id", t.id()).addValue("tenantId", t.tenantId()).addValue("name", t.name())
                .addValue("server", t.serverUrl()).addValue("title", t.title()).addValue("description", t.description())
                .addValue("schema", json.writeValueAsString(t.inputSchema())).addValue("readOnly", t.readOnly())
                .addValue("destructive", t.destructive()).addValue("tier", t.riskTier()).addValue("enabled", t.enabled())
                .addValue("allowed", array(t.allowedGroups())).addValue("approvers", array(t.approverGroups()))
                .addValue("syncedAt", ts(t.syncedAt())));
    }

    @Override
    public void updateSettings(UUID tenantId, String name, boolean enabled, int riskTier, Set<String> allowedGroups,
                               Set<String> approverGroups) {
        jdbc.update("UPDATE tool SET enabled = :enabled, risk_tier = :tier, allowed_groups = CAST(:allowed AS TEXT[]), "
                        + "approver_groups = CAST(:approvers AS TEXT[]), updated_at = now() WHERE tenant_id = :t AND name = :name",
                new MapSqlParameterSource("t", tenantId).addValue("name", name).addValue("enabled", enabled)
                        .addValue("tier", riskTier).addValue("allowed", array(allowedGroups))
                        .addValue("approvers", array(approverGroups)));
    }

    @Override
    public void insert(Action a) {
        jdbc.update("""
                INSERT INTO tool_action (id, tenant_id, tool_name, arguments, reason, risk_tier, status, requested_by,
                    requester_subject, idempotency_key, incident_id, conversation_id, expires_at, created_at, updated_at)
                VALUES (:id, :tenantId, :tool, CAST(:arguments AS jsonb), :reason, :tier, :status, :requestedBy,
                    :requesterSubject, :idempotencyKey, :incidentId, :conversationId, :expiresAt, :createdAt, now())
                """, params(a));
    }

    @Override
    public void update(Action a) {
        jdbc.update("""
                UPDATE tool_action SET status = :status, confirmed_at = :confirmedAt, decided_by = :decidedBy,
                    decided_at = :decidedAt, decision_comment = :comment, executed_by = :executedBy,
                    executed_at = :executedAt, result = CAST(:result AS jsonb), result_text = :resultText, error = :error,
                    expires_at = :expiresAt, updated_at = now()
                WHERE id = :id AND tenant_id = :tenantId
                """, params(a));
    }

    @Override
    public Optional<Action> action(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM tool_action WHERE tenant_id = :t AND id = :id",
                new MapSqlParameterSource("t", tenantId).addValue("id", id), this::action).stream().findFirst();
    }

    @Override
    public Optional<Action> byIdempotencyKey(UUID tenantId, String requesterSubject, String key) {
        return jdbc.query("SELECT * FROM tool_action WHERE tenant_id = :t AND requester_subject = :s AND idempotency_key = :k",
                new MapSqlParameterSource("t", tenantId).addValue("s", requesterSubject).addValue("k", key), this::action)
                .stream().findFirst();
    }

    @Override
    public List<Action> actions(UUID tenantId, Action.Status status, int limit) {
        return jdbc.query("""
                SELECT * FROM tool_action WHERE tenant_id = :t AND (CAST(:status AS TEXT) IS NULL OR status = :status)
                ORDER BY created_at DESC LIMIT :limit""",
                new MapSqlParameterSource("t", tenantId).addValue("status", status == null ? null : status.name())
                        .addValue("limit", limit), this::action);
    }

    @Override
    public List<Action> expired(Instant now) {
        return jdbc.query("""
                SELECT * FROM tool_action WHERE status IN ('PENDING_CONFIRMATION', 'PENDING_APPROVAL') AND expires_at < :now""",
                new MapSqlParameterSource("now", Timestamp.from(now)), this::action);
    }

    private MapSqlParameterSource params(Action a) {
        return new MapSqlParameterSource("id", a.id()).addValue("tenantId", a.tenantId()).addValue("tool", a.toolName())
                .addValue("arguments", json.writeValueAsString(a.arguments())).addValue("reason", a.reason())
                .addValue("tier", a.riskTier()).addValue("status", a.status().name()).addValue("requestedBy", a.requestedBy())
                .addValue("requesterSubject", a.requesterSubject()).addValue("idempotencyKey", a.idempotencyKey())
                .addValue("incidentId", a.incidentId()).addValue("conversationId", a.conversationId())
                .addValue("confirmedAt", ts(a.confirmedAt())).addValue("decidedBy", a.decidedBy())
                .addValue("decidedAt", ts(a.decidedAt())).addValue("comment", a.decisionComment())
                .addValue("executedBy", a.executedBy()).addValue("executedAt", ts(a.executedAt()))
                .addValue("result", a.result() == null ? null : json.writeValueAsString(a.result()))
                .addValue("resultText", a.resultText()).addValue("error", a.error())
                .addValue("expiresAt", ts(a.expiresAt())).addValue("createdAt", ts(a.createdAt()));
    }

    private Tool tool(ResultSet rs, int row) throws SQLException {
        return new Tool(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("name"),
                rs.getString("server_url"), rs.getString("title"), rs.getString("description"),
                json.readValue(rs.getString("input_schema"), MAP), rs.getBoolean("read_only"), rs.getBoolean("destructive"),
                rs.getInt("risk_tier"), rs.getBoolean("enabled"), set(rs.getArray("allowed_groups")),
                set(rs.getArray("approver_groups")), instant(rs, "synced_at"));
    }

    private Action action(ResultSet rs, int row) throws SQLException {
        String result = rs.getString("result");
        return new Action(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("tool_name"),
                json.readValue(rs.getString("arguments"), MAP), rs.getString("reason"), rs.getInt("risk_tier"),
                Action.Status.valueOf(rs.getString("status")), rs.getString("requested_by"),
                rs.getString("requester_subject"), rs.getString("idempotency_key"), rs.getObject("incident_id", UUID.class),
                rs.getObject("conversation_id", UUID.class), instant(rs, "confirmed_at"), rs.getString("decided_by"),
                instant(rs, "decided_at"), rs.getString("decision_comment"), rs.getString("executed_by"),
                instant(rs, "executed_at"), result == null ? null : json.readValue(result, MAP),
                rs.getString("result_text"), rs.getString("error"), instant(rs, "expires_at"), instant(rs, "created_at"));
    }

    static String array(Collection<String> values) {
        StringBuilder text = new StringBuilder("{");
        values.stream().sorted().forEach(v -> text.append(text.length() > 1 ? "," : "")
                .append('"').append(v.replace("\\", "\\\\").replace("\"", "\\\"")).append('"'));
        return text.append('}').toString();
    }

    private static Set<String> set(Array array) throws SQLException {
        return array == null ? Set.of() : Set.copyOf(Arrays.asList((String[]) array.getArray()));
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
