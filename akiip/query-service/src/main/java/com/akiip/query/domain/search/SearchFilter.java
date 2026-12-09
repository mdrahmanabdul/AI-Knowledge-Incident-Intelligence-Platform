package com.akiip.query.domain.search;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Restrictions every search applies. The tenant always comes from the caller's token, never from
 * the request body. Searches also always skip superseded chunks (is_latest = false), deleted
 * documents and PARENT chunks; those rules live in the SQL and cannot be switched off.
 *
 * <p>Day 17: documents can be restricted to groups (document.allowed_groups). A restricted document is only
 * found by users who are in at least one of its groups; an unrestricted one (no groups) by everyone in the tenant.
 *
 * @param tenantId the caller's tenant
 * @param docTypes only these document types (RUNBOOK, POSTMORTEM ...); empty = all types
 * @param groups   the caller's groups (from the token); decide which restricted documents are visible
 */
public record SearchFilter(UUID tenantId, Set<String> docTypes, Set<String> groups) {

    /** Same values as DocType in ingestion-service. */
    public static final Set<String> DOC_TYPES = Set.of(
            "RUNBOOK", "INCIDENT_REPORT", "POSTMORTEM", "API_SPEC", "DESIGN_DOC", "GUIDE", "CODE",
            "CHAT_THREAD", "OTHER");

    public SearchFilter {
        Objects.requireNonNull(tenantId, "tenantId");
        docTypes = docTypes == null ? Set.of() : Set.copyOf(docTypes);
        groups = groups == null ? Set.of() : Set.copyOf(groups);
    }

    /** A filter for a caller without groups: only unrestricted documents. */
    public SearchFilter(UUID tenantId, Set<String> docTypes) {
        this(tenantId, docTypes, Set.of());
    }
}
