package com.akiip.ingestion.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.ingestion.adapter.out.persistence.DocumentEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentRepository;
import com.akiip.ingestion.application.DocumentAcl;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Documents of the tenant (Day 17, used by the web app's document page on Day 28).
 * <pre>
 * GET /api/v1/documents?docType=RUNBOOK&amp;q=kafka&amp;limit=50   documents I may read, newest first
 * GET /api/v1/documents/{id}                                   one document with its versions
 * PUT /api/v1/documents/{id}/acl  {"allowedGroups": ["sre"]}    who may read it (platform admins only)
 * </pre>
 * A restricted document is listed only to members of its groups, exactly like search (Day 17); platform admins
 * see every document of the tenant so that they can manage access.
 */
@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    private static final String VISIBLE = """
            d.tenant_id = :tenantId AND d.status = 'ACTIVE'
              AND (:admin OR cardinality(d.allowed_groups) = 0 OR d.allowed_groups && CAST(:groups AS TEXT[]))""";

    private final NamedParameterJdbcTemplate jdbc;
    private final DocumentRepository documents;

    public DocumentController(NamedParameterJdbcTemplate jdbc, DocumentRepository documents) {
        this.jdbc = jdbc;
        this.documents = documents;
    }

    @GetMapping
    public List<DocumentSummary> list(CurrentUser user,
                                      @RequestParam(value = "docType", required = false) String docType,
                                      @RequestParam(value = "q", required = false) String q,
                                      @RequestParam(value = "limit", defaultValue = "50") int limit) {
        MapSqlParameterSource params = visibility(user)
                .addValue("limit", Math.max(1, Math.min(limit, 200)))
                .addValue("docType", docType == null || docType.isBlank() ? null : docType.strip().toUpperCase(Locale.ROOT))
                .addValue("q", q == null || q.isBlank() ? null : "%" + q.strip().toLowerCase(Locale.ROOT) + "%");
        return jdbc.query("""
                SELECT d.id, d.title, d.doc_type, d.allowed_groups, d.updated_at, v.version_no, v.status AS version_status,
                       v.chunk_count, v.size_bytes, v.author
                FROM document d LEFT JOIN document_version v ON v.id = d.current_version_id
                WHERE %s
                  AND (CAST(:docType AS TEXT) IS NULL OR d.doc_type = :docType)
                  AND (CAST(:q AS TEXT) IS NULL OR lower(d.title) LIKE :q)
                ORDER BY d.updated_at DESC LIMIT :limit""".formatted(VISIBLE), params,
                (rs, row) -> new DocumentSummary(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getString("doc_type"), groups(rs.getArray("allowed_groups")), instant(rs.getTimestamp("updated_at")),
                        (Integer) rs.getObject("version_no"), rs.getString("version_status"),
                        (Integer) rs.getObject("chunk_count"), (Long) rs.getObject("size_bytes"), rs.getString("author")));
    }

    @GetMapping("/{documentId}")
    public DocumentDetail get(CurrentUser user, @PathVariable("documentId") UUID documentId) {
        MapSqlParameterSource params = visibility(user).addValue("id", documentId);
        List<DocumentSummary> found = jdbc.query("""
                SELECT d.id, d.title, d.doc_type, d.allowed_groups, d.updated_at, v.version_no, v.status AS version_status,
                       v.chunk_count, v.size_bytes, v.author
                FROM document d LEFT JOIN document_version v ON v.id = d.current_version_id
                WHERE %s AND d.id = :id""".formatted(VISIBLE), params,
                (rs, row) -> new DocumentSummary(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getString("doc_type"), groups(rs.getArray("allowed_groups")), instant(rs.getTimestamp("updated_at")),
                        (Integer) rs.getObject("version_no"), rs.getString("version_status"),
                        (Integer) rs.getObject("chunk_count"), (Long) rs.getObject("size_bytes"), rs.getString("author")));
        if (found.isEmpty()) {
            throw new ResourceNotFoundException("Document", documentId);
        }
        List<VersionView> versions = jdbc.query("""
                SELECT version_no, status, content_hash, size_bytes, author, chunk_count, ingested_at
                FROM document_version WHERE document_id = :id ORDER BY version_no DESC""",
                new MapSqlParameterSource("id", documentId),
                (rs, row) -> new VersionView(rs.getInt("version_no"), rs.getString("status"), rs.getString("content_hash"),
                        (Long) rs.getObject("size_bytes"), rs.getString("author"), (Integer) rs.getObject("chunk_count"),
                        instant(rs.getTimestamp("ingested_at"))));
        return new DocumentDetail(found.getFirst(), versions);
    }

    /** Takes effect on the next search: the restriction is evaluated at query time, nothing is re-indexed. */
    @PutMapping("/{documentId}/acl")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    @Transactional
    public AclView setAcl(CurrentUser user, @PathVariable("documentId") UUID documentId, @RequestBody AclRequest request) {
        DocumentEntity document = documents.findById(documentId)
                .filter(d -> d.getTenantId().equals(user.tenantId()))
                .orElseThrow(() -> new ResourceNotFoundException("Document", documentId));
        Set<String> groups = DocumentAcl.validated(request.allowedGroups() == null ? List.of() : request.allowedGroups());
        document.setAllowedGroups(groups);
        return new AclView(documentId, groups.stream().sorted().toList());
    }

    private static MapSqlParameterSource visibility(CurrentUser user) {
        StringBuilder literal = new StringBuilder("{");
        user.groups().stream().sorted().forEach(g -> literal.append(literal.length() > 1 ? "," : "")
                .append('"').append(g.replace("\\", "\\\\").replace("\"", "\\\"")).append('"'));
        return new MapSqlParameterSource("tenantId", user.tenantId())
                .addValue("admin", user.isMemberOf("platform-admins"))
                .addValue("groups", literal.append('}').toString());
    }

    private static List<String> groups(Array array) throws java.sql.SQLException {
        return array == null ? List.of() : Arrays.stream((String[]) array.getArray()).sorted().toList();
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record DocumentSummary(UUID id, String title, String docType, List<String> allowedGroups, Instant updatedAt,
                                  Integer versionNo, String versionStatus, Integer chunkCount, Long sizeBytes,
                                  String uploadedBy) {
    }

    public record VersionView(int versionNo, String status, String contentHash, Long sizeBytes, String author,
                              Integer chunkCount, Instant ingestedAt) {
    }

    public record DocumentDetail(DocumentSummary document, List<VersionView> versions) {
    }

    public record AclRequest(List<String> allowedGroups) {
    }

    public record AclView(UUID documentId, List<String> allowedGroups) {
    }
}
