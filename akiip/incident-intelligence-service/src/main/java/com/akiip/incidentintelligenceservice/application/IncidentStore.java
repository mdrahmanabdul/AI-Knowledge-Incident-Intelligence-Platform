package com.akiip.incidentintelligenceservice.application;

import com.akiip.incidentintelligenceservice.domain.Incident;
import com.akiip.incidentintelligenceservice.domain.IncidentEvent;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** PORT: incidents and their timeline, briefings and drafts (tables of migration V9). Everything per tenant. */
public interface IncidentStore {

    void insert(Incident incident);

    void update(Incident incident);

    Optional<Incident> find(UUID tenantId, UUID id);

    Optional<Incident> findByExternalId(UUID tenantId, String source, String externalId);

    List<Incident> list(UUID tenantId, String status, String service, int limit);

    void addEvent(UUID tenantId, IncidentEvent event);

    List<IncidentEvent> timeline(UUID tenantId, UUID incidentId);

    /** A similar past incident and why it matched. */
    record SimilarIncident(Incident incident, double score, List<String> reasons) {
    }

    /**
     * Past incidents like {@code incident}: same alert, same service, shared error signatures and similar text.
     * Only incidents that started after {@code since}, excluding {@code incident} itself.
     */
    List<SimilarIncident> similar(UUID tenantId, Incident incident, Instant since, int limit);

    /** Free-text similar-incident search (an alert payload, an error message). */
    List<SimilarIncident> similarToText(UUID tenantId, String text, List<String> signatures, Instant since, int limit);

    record Briefing(UUID id, UUID incidentId, String content, List<Map<String, Object>> sources,
                    List<Map<String, Object>> similar, List<Map<String, Object>> recentChanges, List<String> warnings,
                    String model, String createdBy, long latencyMs, Instant createdAt) {
    }

    void saveBriefing(UUID tenantId, Briefing briefing);

    Optional<Briefing> latestBriefing(UUID tenantId, UUID incidentId);

    record PostmortemDraft(UUID id, UUID incidentId, String content, String model, String createdBy,
                           UUID publishedDocumentId, Instant createdAt) {
    }

    void saveDraft(UUID tenantId, PostmortemDraft draft);

    /** Day 23: counts and time-to-resolve, grouped for the trends dashboard. */
    Map<String, Object> trends(UUID tenantId, Instant since);
}
