package com.akiip.incidentintelligenceservice.adapter.out.persistence;

import com.akiip.incidentintelligenceservice.application.IncidentStore;
import com.akiip.incidentintelligenceservice.domain.Incident;
import com.akiip.incidentintelligenceservice.domain.IncidentEvent;
import com.akiip.incidentintelligenceservice.domain.IncidentStatus;
import com.akiip.incidentintelligenceservice.domain.Severity;
import org.springframework.jdbc.core.RowMapper;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** {@link IncidentStore} on PostgreSQL (tables of migration V9, owned by ingestion-service). */
@Repository
class JdbcIncidentStore implements IncidentStore {

    private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> LIST_OF_MAPS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    /**
     * Candidates for "similar": same alert, same service, a shared error signature, or matching words.
     * The query words are OR-ed like in chunk search (query-service PgChunkSearchAdapter).
     */
    private static final String SIMILAR_SQL = """
            WITH q AS (
                SELECT CAST(regexp_replace(CAST(plainto_tsquery('english', akiip_search_text(:text)) AS TEXT),
                       ' (&|<->|<[0-9]+>) ', ' | ', 'g') AS TSQUERY) AS query
            )
            SELECT i.*,
                   (i.alert_name IS NOT NULL AND i.alert_name = CAST(:alertName AS TEXT)) AS same_alert,
                   (i.service <> 'unknown' AND i.service = CAST(:service AS TEXT)) AS same_service,
                   ARRAY(SELECT s FROM unnest(i.error_signatures) s WHERE s = ANY(CAST(:signatures AS TEXT[]))) AS shared,
                   ts_rank(i.search_tsv, q.query) AS text_rank
            FROM q, incident i
            WHERE i.tenant_id = :tenantId
              AND (CAST(:id AS UUID) IS NULL OR i.id <> CAST(:id AS UUID))
              AND i.started_at >= :since
              AND (i.alert_name = CAST(:alertName AS TEXT)
                   OR (i.service <> 'unknown' AND i.service = CAST(:service AS TEXT))
                   OR i.error_signatures && CAST(:signatures AS TEXT[])
                   OR i.search_tsv @@ q.query)
            ORDER BY text_rank DESC
            LIMIT 200
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;

    JdbcIncidentStore(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void insert(Incident i) {
        jdbc.update("""
                INSERT INTO incident (id, tenant_id, source, external_id, title, service, severity, status, alert_name,
                    labels, summary, root_cause, root_cause_category, resolution, error_signatures, started_at,
                    acknowledged_at, mitigated_at, resolved_at, created_by, created_at, updated_at)
                VALUES (:id, :tenantId, :source, :externalId, :title, :service, :severity, :status, :alertName,
                    CAST(:labels AS jsonb), :summary, :rootCause, :rootCauseCategory, :resolution, CAST(:signatures AS TEXT[]),
                    :startedAt, :acknowledgedAt, :mitigatedAt, :resolvedAt, :createdBy, :createdAt, :updatedAt)
                """, params(i));
    }

    @Override
    public void update(Incident i) {
        jdbc.update("""
                UPDATE incident SET title = :title, service = :service, severity = :severity, status = :status,
                    summary = :summary, root_cause = :rootCause, root_cause_category = :rootCauseCategory,
                    resolution = :resolution, error_signatures = CAST(:signatures AS TEXT[]),
                    acknowledged_at = :acknowledgedAt, mitigated_at = :mitigatedAt, resolved_at = :resolvedAt,
                    updated_at = :updatedAt
                WHERE id = :id AND tenant_id = :tenantId
                """, params(i));
    }

    @Override
    public Optional<Incident> find(UUID tenantId, UUID id) {
        return jdbc.query("SELECT * FROM incident WHERE tenant_id = :t AND id = :id",
                new MapSqlParameterSource("t", tenantId).addValue("id", id), this::incident).stream().findFirst();
    }

    @Override
    public Optional<Incident> findByExternalId(UUID tenantId, String source, String externalId) {
        return jdbc.query("SELECT * FROM incident WHERE tenant_id = :t AND source = :s AND external_id = :e",
                new MapSqlParameterSource("t", tenantId).addValue("s", source).addValue("e", externalId), this::incident)
                .stream().findFirst();
    }

    @Override
    public List<Incident> list(UUID tenantId, String status, String service, int limit) {
        return jdbc.query("""
                SELECT * FROM incident WHERE tenant_id = :t
                  AND (CAST(:status AS TEXT) IS NULL OR status = :status)
                  AND (CAST(:service AS TEXT) IS NULL OR service = :service)
                ORDER BY started_at DESC LIMIT :limit""",
                new MapSqlParameterSource("t", tenantId).addValue("status", status)
                        .addValue("service", service == null || service.isBlank() ? null : service.strip())
                        .addValue("limit", limit), this::incident);
    }

    @Override
    public void addEvent(UUID tenantId, IncidentEvent e) {
        jdbc.update("""
                INSERT INTO incident_event (id, incident_id, tenant_id, type, actor, message, data, at)
                VALUES (:id, :incidentId, :tenantId, :type, :actor, :message, CAST(:data AS jsonb), :at)
                """, new MapSqlParameterSource("id", e.id()).addValue("incidentId", e.incidentId())
                .addValue("tenantId", tenantId).addValue("type", e.type()).addValue("actor", e.actor())
                .addValue("message", e.message()).addValue("data", json.writeValueAsString(e.data()))
                .addValue("at", Timestamp.from(e.at())));
    }

    @Override
    public List<IncidentEvent> timeline(UUID tenantId, UUID incidentId) {
        return jdbc.query("SELECT * FROM incident_event WHERE tenant_id = :t AND incident_id = :i ORDER BY at, id",
                new MapSqlParameterSource("t", tenantId).addValue("i", incidentId),
                (rs, row) -> new IncidentEvent(rs.getObject("id", UUID.class), rs.getObject("incident_id", UUID.class),
                        rs.getString("type"), rs.getString("actor"), rs.getString("message"),
                        json.readValue(rs.getString("data"), MAP), instant(rs, "at")));
    }

    @Override
    public List<SimilarIncident> similar(UUID tenantId, Incident incident, Instant since, int limit) {
        return rank(jdbc.query(SIMILAR_SQL, new MapSqlParameterSource("tenantId", tenantId).addValue("id", incident.id())
                .addValue("text", incident.describe()).addValue("alertName", incident.alertName())
                .addValue("service", incident.service()).addValue("signatures", arrayLiteral(incident.errorSignatures()))
                .addValue("since", Timestamp.from(since)), this::candidate), incident.errorSignatures().size(), limit);
    }

    @Override
    public List<SimilarIncident> similarToText(UUID tenantId, String text, List<String> signatures, Instant since, int limit) {
        return rank(jdbc.query(SIMILAR_SQL, new MapSqlParameterSource("tenantId", tenantId).addValue("id", null)
                .addValue("text", text).addValue("alertName", null).addValue("service", null)
                .addValue("signatures", arrayLiteral(signatures)).addValue("since", Timestamp.from(since)),
                this::candidate), signatures.size(), limit);
    }

    private record Candidate(Incident incident, boolean sameAlert, boolean sameService, List<String> shared,
                             double textRank) {
    }

    private Candidate candidate(ResultSet rs, int row) throws SQLException {
        return new Candidate(incident(rs, row), rs.getBoolean("same_alert"), rs.getBoolean("same_service"),
                strings(rs.getArray("shared")), rs.getDouble("text_rank"));
    }

    /**
     * score = 0.35 same alert + 0.20 same service + 0.30 share of the error signatures + 0.15 text similarity,
     * +0.05 if the past incident is resolved with a recorded resolution (that is what the responder needs).
     */
    static List<SimilarIncident> rank(List<Candidate> candidates, int signatureCount, int limit) {
        List<SimilarIncident> ranked = new ArrayList<>();
        for (Candidate c : candidates) {
            List<String> reasons = new ArrayList<>();
            double score = 0;
            if (c.sameAlert()) {
                score += 0.35;
                reasons.add("same alert " + c.incident().alertName());
            }
            if (c.sameService()) {
                score += 0.20;
                reasons.add("same service " + c.incident().service());
            }
            if (!c.shared().isEmpty()) {
                score += 0.30 * Math.min(1.0, c.shared().size() / (double) Math.max(1, signatureCount));
                reasons.add("shared error " + String.join(", ", c.shared()));
            }
            if (c.textRank() > 0) {
                score += 0.15 * Math.min(1.0, c.textRank() * 5);
                reasons.add("similar description");
            }
            if (c.incident().status() == IncidentStatus.RESOLVED && c.incident().resolution() != null) {
                score += 0.05;
            }
            ranked.add(new SimilarIncident(c.incident(), Math.round(score * 1000) / 1000.0, List.copyOf(reasons)));
        }
        ranked.sort((a, b) -> Double.compare(b.score(), a.score()));
        return ranked.stream().limit(limit).toList();
    }

    @Override
    public void saveBriefing(UUID tenantId, Briefing b) {
        jdbc.update("""
                INSERT INTO incident_briefing (id, incident_id, tenant_id, content, sources, similar_incidents, recent_changes,
                    warnings, model, created_by, latency_ms, created_at)
                VALUES (:id, :incidentId, :tenantId, :content, CAST(:sources AS jsonb), CAST(:similar AS jsonb),
                    CAST(:changes AS jsonb), CAST(:warnings AS jsonb), :model, :createdBy, :latency, :createdAt)
                """, new MapSqlParameterSource("id", b.id()).addValue("incidentId", b.incidentId())
                .addValue("tenantId", tenantId).addValue("content", b.content())
                .addValue("sources", json.writeValueAsString(b.sources()))
                .addValue("similar", json.writeValueAsString(b.similar()))
                .addValue("changes", json.writeValueAsString(b.recentChanges()))
                .addValue("warnings", json.writeValueAsString(b.warnings())).addValue("model", b.model())
                .addValue("createdBy", b.createdBy()).addValue("latency", (int) b.latencyMs())
                .addValue("createdAt", Timestamp.from(b.createdAt())));
    }

    @Override
    public Optional<Briefing> latestBriefing(UUID tenantId, UUID incidentId) {
        return jdbc.query("""
                SELECT * FROM incident_briefing WHERE tenant_id = :t AND incident_id = :i ORDER BY created_at DESC LIMIT 1""",
                new MapSqlParameterSource("t", tenantId).addValue("i", incidentId),
                (rs, row) -> new Briefing(rs.getObject("id", UUID.class), rs.getObject("incident_id", UUID.class),
                        rs.getString("content"), json.readValue(rs.getString("sources"), LIST_OF_MAPS),
                        json.readValue(rs.getString("similar_incidents"), LIST_OF_MAPS),
                        json.readValue(rs.getString("recent_changes"), LIST_OF_MAPS),
                        json.readValue(rs.getString("warnings"), STRINGS), rs.getString("model"),
                        rs.getString("created_by"), rs.getInt("latency_ms"), instant(rs, "created_at")))
                .stream().findFirst();
    }

    @Override
    public void saveDraft(UUID tenantId, PostmortemDraft d) {
        jdbc.update("""
                INSERT INTO postmortem_draft (id, incident_id, tenant_id, content, model, created_by, published_document_id, created_at)
                VALUES (:id, :incidentId, :tenantId, :content, :model, :createdBy, :documentId, :createdAt)
                """, new MapSqlParameterSource("id", d.id()).addValue("incidentId", d.incidentId())
                .addValue("tenantId", tenantId).addValue("content", d.content()).addValue("model", d.model())
                .addValue("createdBy", d.createdBy()).addValue("documentId", d.publishedDocumentId())
                .addValue("createdAt", Timestamp.from(d.createdAt())));
    }

    @Override
    public Map<String, Object> trends(UUID tenantId, Instant since) {
        MapSqlParameterSource p = new MapSqlParameterSource("t", tenantId).addValue("since", Timestamp.from(since));
        String ttr = "extract(epoch FROM (resolved_at - started_at)) / 60";
        Map<String, Object> trends = new LinkedHashMap<>();
        trends.put("since", since.toString());
        trends.put("totals", jdbc.queryForMap("""
                SELECT count(*) AS incidents,
                       count(*) FILTER (WHERE status <> 'RESOLVED') AS open,
                       count(*) FILTER (WHERE severity IN ('SEV1', 'SEV2')) AS major,
                       round(CAST(avg(%s) FILTER (WHERE resolved_at IS NOT NULL) AS numeric), 1) AS mttr_minutes
                FROM incident WHERE tenant_id = :t AND started_at >= :since""".formatted(ttr), p));
        trends.put("byMonth", jdbc.queryForList("""
                SELECT to_char(date_trunc('month', started_at AT TIME ZONE 'Asia/Kolkata'), 'YYYY-MM') AS month,
                       count(*) AS incidents,
                       count(*) FILTER (WHERE severity IN ('SEV1', 'SEV2')) AS major,
                       round(CAST(avg(%1$s) FILTER (WHERE resolved_at IS NOT NULL) AS numeric), 1) AS mttr_minutes,
                       round(CAST(percentile_cont(0.5) WITHIN GROUP (ORDER BY %1$s) FILTER (WHERE resolved_at IS NOT NULL) AS numeric), 1)
                           AS median_ttr_minutes
                FROM incident WHERE tenant_id = :t AND started_at >= :since GROUP BY 1 ORDER BY 1""".formatted(ttr), p));
        trends.put("byService", jdbc.queryForList("""
                SELECT service, count(*) AS incidents,
                       round(CAST(avg(%s) FILTER (WHERE resolved_at IS NOT NULL) AS numeric), 1) AS mttr_minutes
                FROM incident WHERE tenant_id = :t AND started_at >= :since GROUP BY service ORDER BY 2 DESC LIMIT 20"""
                .formatted(ttr), p));
        trends.put("bySeverity", jdbc.queryForList("""
                SELECT severity, count(*) AS incidents FROM incident WHERE tenant_id = :t AND started_at >= :since
                GROUP BY severity ORDER BY severity""", p));
        trends.put("byRootCause", jdbc.queryForList("""
                SELECT COALESCE(root_cause_category, 'UNKNOWN') AS category, count(*) AS incidents
                FROM incident WHERE tenant_id = :t AND started_at >= :since GROUP BY 1 ORDER BY 2 DESC""", p));
        trends.put("topAlerts", jdbc.queryForList("""
                SELECT alert_name, count(*) AS incidents FROM incident
                WHERE tenant_id = :t AND started_at >= :since AND alert_name IS NOT NULL
                GROUP BY alert_name ORDER BY 2 DESC LIMIT 10""", p));
        return trends;
    }

    private MapSqlParameterSource params(Incident i) {
        return new MapSqlParameterSource("id", i.id()).addValue("tenantId", i.tenantId()).addValue("source", i.source())
                .addValue("externalId", i.externalId()).addValue("title", i.title()).addValue("service", i.service())
                .addValue("severity", i.severity().name()).addValue("status", i.status().name())
                .addValue("alertName", i.alertName()).addValue("labels", json.writeValueAsString(i.labels()))
                .addValue("summary", i.summary()).addValue("rootCause", i.rootCause())
                .addValue("rootCauseCategory", i.rootCauseCategory()).addValue("resolution", i.resolution())
                .addValue("signatures", arrayLiteral(i.errorSignatures()))
                .addValue("startedAt", ts(i.startedAt())).addValue("acknowledgedAt", ts(i.acknowledgedAt()))
                .addValue("mitigatedAt", ts(i.mitigatedAt())).addValue("resolvedAt", ts(i.resolvedAt()))
                .addValue("createdBy", i.createdBy()).addValue("createdAt", ts(i.createdAt()))
                .addValue("updatedAt", ts(i.updatedAt()));
    }

    private Incident incident(ResultSet rs, int row) throws SQLException {
        return new Incident(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getString("source"),
                rs.getString("external_id"), rs.getString("title"), rs.getString("service"),
                Severity.valueOf(rs.getString("severity")), IncidentStatus.valueOf(rs.getString("status")),
                rs.getString("alert_name"), json.readValue(rs.getString("labels"), LABELS), rs.getString("summary"),
                rs.getString("root_cause"), rs.getString("root_cause_category"), rs.getString("resolution"),
                strings(rs.getArray("error_signatures")), instant(rs, "started_at"), instant(rs, "acknowledged_at"),
                instant(rs, "mitigated_at"), instant(rs, "resolved_at"), rs.getString("created_by"),
                instant(rs, "created_at"), instant(rs, "updated_at"));
    }

    static String arrayLiteral(Collection<String> values) {
        StringBuilder text = new StringBuilder("{");
        for (String value : values) {
            if (text.length() > 1) {
                text.append(',');
            }
            text.append('"').append(value.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        return text.append('}').toString();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
