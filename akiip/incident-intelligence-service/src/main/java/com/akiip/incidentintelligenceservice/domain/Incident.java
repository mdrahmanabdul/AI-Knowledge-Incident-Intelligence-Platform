package com.akiip.incidentintelligenceservice.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** An incident (table incident, migration V9). */
public record Incident(UUID id, UUID tenantId, String source, String externalId, String title, String service,
                       Severity severity, IncidentStatus status, String alertName, Map<String, String> labels,
                       String summary, String rootCause, String rootCauseCategory, String resolution,
                       List<String> errorSignatures, Instant startedAt, Instant acknowledgedAt, Instant mitigatedAt,
                       Instant resolvedAt, String createdBy, Instant createdAt, Instant updatedAt) {

    public Incident {
        labels = labels == null ? Map.of() : Map.copyOf(labels);
        errorSignatures = errorSignatures == null ? List.of() : List.copyOf(errorSignatures);
    }

    /** Time to resolve, null while open. */
    public Duration timeToResolve() {
        return resolvedAt == null ? null : Duration.between(startedAt, resolvedAt);
    }

    /** A short text describing what is going on: what search and the LLM get. */
    public String describe() {
        StringBuilder text = new StringBuilder(title);
        if (alertName != null) {
            text.append(". Alert ").append(alertName);
        }
        text.append(". Service ").append(service);
        if (!errorSignatures.isEmpty()) {
            text.append(". Errors ").append(String.join(", ", errorSignatures));
        }
        if (summary != null && !summary.isBlank()) {
            text.append(". ").append(summary);
        }
        return text.toString();
    }
}
