package com.akiip.toolexecutionservice.adapter.out.persistence;

import com.akiip.toolexecutionservice.application.AuditLog;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * {@link AuditLog} on PostgreSQL: append-only (a trigger rejects UPDATE/DELETE, migration V10) and hash-chained per
 * tenant. An advisory lock per tenant serialises appends, so two events can never claim the same predecessor.
 */
@Repository
class JdbcAuditLog implements AuditLog {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    JdbcAuditLog(NamedParameterJdbcTemplate jdbc, TransactionTemplate transaction, JsonMapper json) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.json = json;
    }

    @Override
    public void append(UUID tenantId, String actor, String type, UUID actionId, Map<String, Object> details) {
        transaction.executeWithoutResult(status -> {
            MapSqlParameterSource tenant = new MapSqlParameterSource("t", tenantId);
            jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext(CAST(:t AS TEXT)))", tenant, Object.class);
            String prev = jdbc.query("SELECT hash FROM audit_event WHERE tenant_id = :t ORDER BY id DESC LIMIT 1", tenant,
                    (rs, row) -> rs.getString(1)).stream().findFirst().orElse(null);
            Instant at = Instant.now().truncatedTo(ChronoUnit.MILLIS);
            String canonical = canonical(details);
            String hash = hash(prev, tenantId, at, actor, type, actionId, canonical);
            jdbc.update("""
                    INSERT INTO audit_event (tenant_id, at, actor, type, action_id, details, prev_hash, hash)
                    VALUES (:t, :at, :actor, :type, :actionId, CAST(:details AS jsonb), :prev, :hash)""",
                    tenant.addValue("at", Timestamp.from(at)).addValue("actor", actor).addValue("type", type)
                            .addValue("actionId", actionId).addValue("details", canonical).addValue("prev", prev)
                            .addValue("hash", hash));
        });
    }

    @Override
    public List<Entry> recent(UUID tenantId, int limit) {
        return jdbc.query("SELECT * FROM audit_event WHERE tenant_id = :t ORDER BY id DESC LIMIT :limit",
                new MapSqlParameterSource("t", tenantId).addValue("limit", limit),
                (rs, row) -> new Entry(rs.getLong("id"), rs.getTimestamp("at").toInstant().toString(), rs.getString("actor"),
                        rs.getString("type"), rs.getObject("action_id", UUID.class),
                        json.readValue(rs.getString("details"), MAP), rs.getString("prev_hash"), rs.getString("hash")));
    }

    @Override
    public Long firstBrokenLink(UUID tenantId) {
        String[] prev = {null};
        Long[] broken = {null};
        jdbc.query("SELECT * FROM audit_event WHERE tenant_id = :t ORDER BY id", new MapSqlParameterSource("t", tenantId),
                rs -> {
                    if (broken[0] != null) {
                        return;
                    }
                    Map<String, Object> details = json.readValue(rs.getString("details"), MAP);
                    String expected = hash(prev[0], tenantId, rs.getTimestamp("at").toInstant(), rs.getString("actor"),
                            rs.getString("type"), rs.getObject("action_id", UUID.class), canonical(details));
                    boolean linkOk = prev[0] == null ? rs.getString("prev_hash") == null : prev[0].equals(rs.getString("prev_hash"));
                    if (!linkOk || !expected.equals(rs.getString("hash"))) {
                        broken[0] = rs.getLong("id");
                    }
                    prev[0] = rs.getString("hash");
                });
        return broken[0];
    }

    /** JSON with keys sorted at every level: the same details always give the same text, so the same hash. */
    String canonical(Map<String, Object> details) {
        return json.writeValueAsString(sorted(details));
    }

    @SuppressWarnings("unchecked")
    private static Object sorted(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new TreeMap<>();
            map.forEach((k, v) -> copy.put(String.valueOf(k), sorted(v)));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(JdbcAuditLog::sorted).toList();
        }
        return value;
    }

    static String hash(String prev, UUID tenantId, Instant at, String actor, String type, UUID actionId, String details) {
        String text = (prev == null ? "" : prev) + "|" + tenantId + "|" + at.toEpochMilli() + "|" + actor + "|" + type
                + "|" + (actionId == null ? "" : actionId) + "|" + details;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
