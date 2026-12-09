package com.akiip.query.domain.search;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Restrictions every search applies. The tenant always comes from the caller's token, never from
 * the request body. Searches also always skip superseded chunks (is_latest = false), deleted
 * documents and PARENT chunks; those rules live in the SQL and cannot be switched off.
 *
 * @param tenantId the caller's tenant
 * @param docTypes only these document types (RUNBOOK, POSTMORTEM ...); empty = all types
 */
public record SearchFilter(UUID tenantId, Set<String> docTypes) {

    /** Same values as DocType in ingestion-service. */
    public static final Set<String> DOC_TYPES = Set.of(
            "RUNBOOK", "INCIDENT_REPORT", "POSTMORTEM", "API_SPEC", "DESIGN_DOC", "GUIDE", "CODE",
            "CHAT_THREAD", "OTHER");

    public SearchFilter {
        Objects.requireNonNull(tenantId, "tenantId");
        docTypes = docTypes == null ? Set.of() : Set.copyOf(docTypes);
    }
}
