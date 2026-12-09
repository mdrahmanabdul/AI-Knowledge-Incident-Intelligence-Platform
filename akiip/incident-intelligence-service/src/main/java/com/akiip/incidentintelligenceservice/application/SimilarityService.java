package com.akiip.incidentintelligenceservice.application;

import com.akiip.commons.security.CurrentUser;
import com.akiip.incidentintelligenceservice.domain.Incident;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Similar incidents (Day 21), from two places:
 * <ol>
 *   <li><b>Past incidents</b> in the incident table: same alert, same service, shared error signatures, similar
 *       words (PostgreSQL full-text). Each match says why it matched.</li>
 *   <li><b>Documents</b>: postmortems, incident reports and chat threads found by the hybrid search of
 *       query-service (with the caller's token, so document permissions apply).</li>
 * </ol>
 */
@Service
public class SimilarityService {

    private static final Logger log = LoggerFactory.getLogger(SimilarityService.class);
    static final List<String> HISTORY_TYPES = List.of("POSTMORTEM", "INCIDENT_REPORT", "CHAT_THREAD");

    private final IncidentStore store;
    private final KnowledgeClient knowledge;
    private final IncidentProperties properties;
    private final Clock clock;

    public SimilarityService(IncidentStore store, KnowledgeClient knowledge, IncidentProperties properties, Clock clock) {
        this.store = store;
        this.knowledge = knowledge;
        this.properties = properties;
        this.clock = clock;
    }

    public record Similar(List<IncidentStore.SimilarIncident> incidents, List<KnowledgeClient.Hit> documents,
                          List<String> warnings) {
    }

    public Similar forIncident(Incident incident, String token, int limit) {
        Instant since = Instant.now(clock).minus(Duration.ofDays(properties.similarLookbackDays()));
        List<IncidentStore.SimilarIncident> incidents = store.similar(incident.tenantId(), incident, since, limit);
        List<String> warnings = new ArrayList<>();
        List<KnowledgeClient.Hit> documents = documents(token, incident.describe(), limit, warnings);
        return new Similar(incidents, documents, warnings);
    }

    public Similar forText(CurrentUser user, String token, String text, int limit) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("'text' is required: an alert, an error message or a description.");
        }
        Instant since = Instant.now(clock).minus(Duration.ofDays(properties.similarLookbackDays()));
        List<IncidentStore.SimilarIncident> incidents = store.similarToText(user.tenantId(), text,
                SignatureExtractor.extract(text), since, limit);
        List<String> warnings = new ArrayList<>();
        return new Similar(incidents, documents(token, text, limit, warnings), warnings);
    }

    /** Distinct documents, best first. Search problems become a warning: past incidents are still useful. */
    private List<KnowledgeClient.Hit> documents(String token, String text, int limit, List<String> warnings) {
        try {
            Map<UUID, KnowledgeClient.Hit> byDocument = new LinkedHashMap<>();
            for (KnowledgeClient.Hit hit : knowledge.search(token, shorten(text), HISTORY_TYPES, 10)) {
                byDocument.putIfAbsent(hit.documentId(), hit);
            }
            return byDocument.values().stream().limit(limit).toList();
        } catch (RuntimeException e) {
            log.warn("Document search for similar incidents failed: {}", e.toString());
            warnings.add("Postmortems and incident reports could not be searched: " + e.getMessage());
            return List.of();
        }
    }

    static String shorten(String text) {
        return text.length() <= 1500 ? text : text.substring(0, 1500);
    }
}
