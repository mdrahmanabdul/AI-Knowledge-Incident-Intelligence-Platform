package com.akiip.query.adapter.out.persistence;

import com.akiip.query.application.answer.Citation;
import com.akiip.query.application.conversation.Conversation;
import com.akiip.query.application.conversation.ConversationPort;
import com.akiip.query.application.conversation.Feedback;
import com.akiip.query.application.conversation.StoredMessage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** {@link ConversationPort} on PostgreSQL (tables of migration V6, owned by ingestion-service). */
@Repository
class JdbcConversationAdapter implements ConversationPort {

    private static final TypeReference<List<Citation>> CITATIONS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private static final String CONVERSATION_COLUMNS = """
            c.id, c.tenant_id, c.user_subject, c.title, c.incident_id, c.created_at, c.updated_at,
            (SELECT count(*) FROM message m WHERE m.conversation_id = c.id) AS message_count""";

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;
    private final MeterRegistry meters;

    JdbcConversationAdapter(NamedParameterJdbcTemplate jdbc, JsonMapper json, ObjectProvider<MeterRegistry> meters) {
        this.jdbc = jdbc;
        this.json = json;
        this.meters = meters.getIfAvailable(SimpleMeterRegistry::new);
    }

    @Override
    public void create(Conversation c) {
        jdbc.update("""
                INSERT INTO conversation (id, tenant_id, user_subject, title, incident_id, created_at, updated_at)
                VALUES (:id, :tenantId, :subject, :title, :incidentId, :createdAt, :updatedAt)
                """, new MapSqlParameterSource()
                .addValue("id", c.id()).addValue("tenantId", c.tenantId()).addValue("subject", c.userSubject())
                .addValue("title", c.title()).addValue("incidentId", c.incidentId())
                .addValue("createdAt", Timestamp.from(c.createdAt())).addValue("updatedAt", Timestamp.from(c.updatedAt())));
    }

    @Override
    public Optional<Conversation> find(UUID tenantId, UUID conversationId) {
        return jdbc.query("SELECT " + CONVERSATION_COLUMNS + " FROM conversation c WHERE c.tenant_id = :t AND c.id = :id",
                new MapSqlParameterSource("t", tenantId).addValue("id", conversationId), this::conversation)
                .stream().findFirst();
    }

    @Override
    public List<Conversation> list(UUID tenantId, String userSubject, int limit) {
        return jdbc.query("SELECT " + CONVERSATION_COLUMNS + " " + """
                 FROM conversation c WHERE c.tenant_id = :t AND c.user_subject = :s
                 ORDER BY c.updated_at DESC LIMIT :limit""",
                new MapSqlParameterSource("t", tenantId).addValue("s", userSubject).addValue("limit", limit),
                this::conversation);
    }

    @Override
    public List<StoredMessage> messages(UUID conversationId, int limit) {
        List<StoredMessage> newestFirst = jdbc.query("""
                SELECT * FROM message WHERE conversation_id = :id ORDER BY created_at DESC, role DESC LIMIT :limit
                """, new MapSqlParameterSource("id", conversationId).addValue("limit", limit), messageRow());
        List<StoredMessage> oldestFirst = new ArrayList<>(newestFirst);
        java.util.Collections.reverse(oldestFirst);
        return oldestFirst;
    }

    @Override
    public void save(UUID tenantId, StoredMessage m) {
        jdbc.update("""
                INSERT INTO message (id, conversation_id, tenant_id, role, content, standalone_question, retrieval_log_id,
                                     abstained, abstain_reason, confidence, groundedness, citations, warnings, model,
                                     prompt_tokens, completion_tokens, latency_ms, created_at)
                VALUES (:id, :conversationId, :tenantId, :role, :content, :standalone, :retrievalLogId,
                        :abstained, :abstainReason, :confidence, :groundedness, CAST(:citations AS jsonb),
                        CAST(:warnings AS jsonb), :model, :promptTokens, :completionTokens, :latencyMs, :createdAt)
                """, new MapSqlParameterSource()
                .addValue("id", m.id()).addValue("conversationId", m.conversationId()).addValue("tenantId", tenantId)
                .addValue("role", m.role().name()).addValue("content", m.content())
                .addValue("standalone", m.standaloneQuestion()).addValue("retrievalLogId", m.retrievalLogId())
                .addValue("abstained", m.abstained()).addValue("abstainReason", m.abstainReason())
                .addValue("confidence", m.confidence()).addValue("groundedness", m.groundedness())
                .addValue("citations", json.writeValueAsString(m.citations()))
                .addValue("warnings", json.writeValueAsString(m.warnings()))
                .addValue("model", m.model()).addValue("promptTokens", m.promptTokens())
                .addValue("completionTokens", m.completionTokens()).addValue("latencyMs", m.latencyMs())
                .addValue("createdAt", Timestamp.from(m.createdAt())));
        if (m.role() == StoredMessage.Role.ASSISTANT) {
            // Day 30: answers by outcome; abstain rate = abstained="true" / all
            Counter.builder("akiip.answers").description("Answers given in conversations")
                    .tag("abstained", String.valueOf(m.abstained()))
                    .tag("reason", m.abstainReason() == null ? "none" : m.abstainReason())
                    .tag("confidence", m.confidence() == null ? "none" : m.confidence())
                    .register(meters).increment();
        }
    }

    @Override
    public void touch(UUID conversationId, String newTitle) {
        jdbc.update("UPDATE conversation SET updated_at = now(), title = COALESCE(:title, title) WHERE id = :id",
                new MapSqlParameterSource("id", conversationId).addValue("title", newTitle));
    }

    @Override
    public Optional<MessageInConversation> findMessage(UUID tenantId, UUID messageId) {
        List<StoredMessage> found = jdbc.query("SELECT * FROM message WHERE tenant_id = :t AND id = :id",
                new MapSqlParameterSource("t", tenantId).addValue("id", messageId), messageRow());
        if (found.isEmpty()) {
            return Optional.empty();
        }
        StoredMessage message = found.getFirst();
        return find(tenantId, message.conversationId()).map(c -> new MessageInConversation(message, c));
    }

    @Override
    public void saveFeedback(UUID tenantId, Feedback f) {
        jdbc.update("""
                INSERT INTO message_feedback (id, message_id, tenant_id, user_subject, rating, reasons, comment, created_at)
                VALUES (:id, :messageId, :tenantId, :subject, :rating, CAST(:reasons AS TEXT[]), :comment, :createdAt)
                ON CONFLICT (message_id, user_subject)
                DO UPDATE SET rating = EXCLUDED.rating, reasons = EXCLUDED.reasons, comment = EXCLUDED.comment,
                              created_at = EXCLUDED.created_at
                """, new MapSqlParameterSource()
                .addValue("id", UUID.randomUUID()).addValue("messageId", f.messageId()).addValue("tenantId", tenantId)
                .addValue("subject", f.userSubject()).addValue("rating", f.rating().name())
                .addValue("reasons", PgChunkSearchAdapter.groupsLiteral(new java.util.LinkedHashSet<>(f.reasons())))
                .addValue("comment", f.comment()).addValue("createdAt", Timestamp.from(f.createdAt())));
        Counter.builder("akiip.feedback").tag("rating", f.rating().name()).register(meters).increment();
    }

    private Conversation conversation(ResultSet rs, int row) throws SQLException {
        return new Conversation(rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class),
                rs.getString("user_subject"), rs.getString("title"), rs.getObject("incident_id", UUID.class),
                instant(rs, "created_at"), instant(rs, "updated_at"), rs.getInt("message_count"));
    }

    private RowMapper<StoredMessage> messageRow() {
        return (rs, row) -> new StoredMessage(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class),
                StoredMessage.Role.valueOf(rs.getString("role")), rs.getString("content"),
                rs.getString("standalone_question"), rs.getObject("retrieval_log_id", UUID.class),
                rs.getBoolean("abstained"), rs.getString("abstain_reason"), rs.getString("confidence"),
                (Double) rs.getObject("groundedness"), json.readValue(rs.getString("citations"), CITATIONS),
                json.readValue(rs.getString("warnings"), STRINGS), rs.getString("model"),
                (Integer) rs.getObject("prompt_tokens"), (Integer) rs.getObject("completion_tokens"),
                (Integer) rs.getObject("latency_ms"), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
