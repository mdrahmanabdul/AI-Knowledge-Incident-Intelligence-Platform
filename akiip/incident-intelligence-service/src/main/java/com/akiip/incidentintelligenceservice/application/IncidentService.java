package com.akiip.incidentintelligenceservice.application;

import com.akiip.commons.security.CurrentUser;
import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.incidentintelligenceservice.domain.Incident;
import com.akiip.incidentintelligenceservice.domain.IncidentEvent;
import com.akiip.incidentintelligenceservice.domain.IncidentStatus;
import com.akiip.incidentintelligenceservice.domain.Severity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Incidents (Day 21): created by Alertmanager or by hand, updated through their lifecycle, with a timeline.
 * <pre>
 *  firing alert, new fingerprint     -> new incident TRIGGERED (+ automatic briefing, Day 22)
 *  firing alert, incident open       -> nothing new (Alertmanager repeats notifications)
 *  firing alert, incident RESOLVED   -> reopened
 *  resolved alert                    -> RESOLVED, resolved_at = the alert's endsAt
 * </pre>
 */
@Service
public class IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentService.class);
    public static final String ALERTMANAGER = "ALERTMANAGER";
    public static final String MANUAL = "MANUAL";

    private final IncidentStore store;
    private final Clock clock;

    public IncidentService(IncidentStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public record CreateCommand(String title, String service, String severity, String summary, String alertName,
                                Instant startedAt, Map<String, String> labels) {
    }

    public record UpdateCommand(String status, String severity, String service, String summary, String rootCause,
                                String rootCauseCategory, String resolution) {
    }

    public Incident create(CurrentUser user, CreateCommand command) {
        if (command.title() == null || command.title().isBlank()) {
            throw new IllegalArgumentException("'title' is required.");
        }
        Instant now = Instant.now(clock);
        Severity severity = command.severity() == null ? Severity.SEV3 : Severity.parse(command.severity());
        Incident incident = new Incident(UUID.randomUUID(), user.tenantId(), MANUAL, null, command.title().strip(),
                blankToDefault(command.service(), "unknown"), severity, IncidentStatus.TRIGGERED, command.alertName(),
                command.labels(), command.summary(), null, null, null,
                SignatureExtractor.extract(command.title(), command.summary()),
                command.startedAt() == null ? now : command.startedAt(), null, null, null, user.username(), now, now);
        store.insert(incident);
        event(incident, IncidentEvent.NOTE, user.username(), "Incident opened by " + user.username(), Map.of());
        return incident;
    }

    public Incident update(CurrentUser user, UUID id, UpdateCommand command) {
        Incident current = get(user, id);
        Instant now = Instant.now(clock);
        IncidentStatus status = command.status() == null ? current.status() : IncidentStatus.parse(command.status());
        Severity severity = command.severity() == null ? current.severity() : Severity.parse(command.severity());
        Incident updated = new Incident(current.id(), current.tenantId(), current.source(), current.externalId(),
                current.title(), blankToDefault(command.service(), current.service()), severity, status,
                current.alertName(), current.labels(), keep(command.summary(), current.summary()),
                keep(command.rootCause(), current.rootCause()),
                keep(command.rootCauseCategory(), current.rootCauseCategory()),
                keep(command.resolution(), current.resolution()),
                merge(current.errorSignatures(), SignatureExtractor.extract(command.summary(), command.rootCause())),
                current.startedAt(),
                status == IncidentStatus.ACKNOWLEDGED && current.acknowledgedAt() == null ? now : current.acknowledgedAt(),
                status == IncidentStatus.MITIGATED && current.mitigatedAt() == null ? now : current.mitigatedAt(),
                status == IncidentStatus.RESOLVED ? (current.resolvedAt() == null ? now : current.resolvedAt()) : null,
                current.createdBy(), current.createdAt(), now);
        store.update(updated);
        if (status != current.status()) {
            event(updated, IncidentEvent.STATUS_CHANGED, user.username(),
                    "Status " + current.status() + " -> " + status, Map.of("from", current.status().name(), "to", status.name()));
        }
        if (severity != current.severity()) {
            event(updated, IncidentEvent.UPDATED, user.username(), "Severity " + current.severity() + " -> " + severity, Map.of());
        }
        if (command.rootCause() != null || command.resolution() != null) {
            event(updated, IncidentEvent.UPDATED, user.username(), "Root cause / resolution updated", Map.of());
        }
        return updated;
    }

    public IncidentEvent addNote(CurrentUser user, UUID id, String message) {
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("'message' is required.");
        }
        Incident incident = get(user, id);
        return event(incident, IncidentEvent.NOTE, user.username(), message.strip(), Map.of());
    }

    public Incident get(CurrentUser user, UUID id) {
        return store.find(user.tenantId(), id).orElseThrow(() -> new ResourceNotFoundException("Incident", id));
    }

    public List<Incident> list(CurrentUser user, String status, String service, int limit) {
        if (status != null && !status.isBlank()) {
            IncidentStatus.parse(status);   // validates
        }
        return store.list(user.tenantId(), status == null || status.isBlank() ? null : status.strip().toUpperCase(),
                service, Math.max(1, Math.min(limit, 200)));
    }

    public List<IncidentEvent> timeline(CurrentUser user, UUID id) {
        get(user, id);
        return store.timeline(user.tenantId(), id);
    }

    /** What an Alertmanager notification changed. */
    public record AlertResult(List<UUID> opened, List<UUID> reopened, List<UUID> resolved, int unchanged) {
    }

    public AlertResult ingest(UUID tenantId, AlertmanagerPayload payload) {
        List<UUID> opened = new ArrayList<>();
        List<UUID> reopened = new ArrayList<>();
        List<UUID> resolved = new ArrayList<>();
        int unchanged = 0;
        Instant now = Instant.now(clock);
        for (AlertmanagerPayload.Alert alert : payload.alerts()) {
            String fingerprint = alert.fingerprint() == null || alert.fingerprint().isBlank()
                    ? fingerprint(alert.labels()) : alert.fingerprint();
            Incident existing = store.findByExternalId(tenantId, ALERTMANAGER, fingerprint).orElse(null);
            String alertName = alert.labels().getOrDefault("alertname", "unknown-alert");
            if (alert.firing()) {
                if (existing == null) {
                    Incident incident = fromAlert(tenantId, fingerprint, alert, alertName, now);
                    store.insert(incident);
                    event(incident, IncidentEvent.ALERT_FIRING, "alertmanager", alertName + " firing",
                            Map.of("labels", alert.labels(), "generatorURL", String.valueOf(alert.generatorURL())));
                    opened.add(incident.id());
                    log.info("Alert {} opened incident {} ({})", alertName, incident.id(), incident.severity());
                } else if (existing.status() == IncidentStatus.RESOLVED) {
                    Incident again = withStatus(existing, IncidentStatus.TRIGGERED, null, now);
                    store.update(again);
                    event(again, IncidentEvent.ALERT_FIRING, "alertmanager", alertName + " firing again: incident reopened", Map.of());
                    reopened.add(existing.id());
                } else {
                    unchanged++;
                }
            } else if (existing != null && existing.status() != IncidentStatus.RESOLVED) {
                Instant end = alert.endsAt() == null || alert.endsAt().getEpochSecond() <= 0 ? now : alert.endsAt();
                Incident done = withStatus(existing, IncidentStatus.RESOLVED, end, now);
                store.update(done);
                event(done, IncidentEvent.ALERT_RESOLVED, "alertmanager", alertName + " resolved", Map.of());
                resolved.add(existing.id());
            } else {
                unchanged++;
            }
        }
        return new AlertResult(opened, reopened, resolved, unchanged);
    }

    private Incident fromAlert(UUID tenantId, String fingerprint, AlertmanagerPayload.Alert alert, String alertName,
                               Instant now) {
        Map<String, String> labels = alert.labels();
        Map<String, String> notes = alert.annotations();
        String service = firstNonBlank(labels.get("service"), labels.get("app"), labels.get("job"), "unknown");
        String title = firstNonBlank(notes.get("summary"), notes.get("title"), alertName);
        String summary = firstNonBlank(notes.get("description"), notes.get("message"), null);
        Severity severity = Severity.fromAlertLabel(firstNonBlank(labels.get("akiip_severity"), labels.get("severity"), null));
        return new Incident(UUID.randomUUID(), tenantId, ALERTMANAGER, fingerprint, alertName + ": " + title, service,
                severity, IncidentStatus.TRIGGERED, alertName, labels, summary, null, null, null,
                SignatureExtractor.extract(title, summary, String.join(" ", labels.values())),
                alert.startsAt() == null ? now : alert.startsAt(), null, null, null, "alertmanager", now, now);
    }

    private static Incident withStatus(Incident i, IncidentStatus status, Instant resolvedAt, Instant now) {
        return new Incident(i.id(), i.tenantId(), i.source(), i.externalId(), i.title(), i.service(), i.severity(),
                status, i.alertName(), i.labels(), i.summary(), i.rootCause(), i.rootCauseCategory(), i.resolution(),
                i.errorSignatures(), i.startedAt(), i.acknowledgedAt(), i.mitigatedAt(), resolvedAt, i.createdBy(),
                i.createdAt(), now);
    }

    IncidentEvent event(Incident incident, String type, String actor, String message, Map<String, Object> data) {
        IncidentEvent event = new IncidentEvent(UUID.randomUUID(), incident.id(), type, actor, message,
                new LinkedHashMap<>(data), Instant.now(clock));
        store.addEvent(incident.tenantId(), event);
        return event;
    }

    /** Alertmanager's fingerprint when it sends none: a hash of the sorted labels. */
    static String fingerprint(Map<String, String> labels) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(new TreeMap<>(labels).toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> merge(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        b.stream().filter(s -> !all.contains(s)).forEach(all::add);
        return all;
    }

    private static String keep(String update, String current) {
        return update == null ? current : update.isBlank() ? null : update.strip();
    }

    private static String blankToDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return null;
    }
}
