package com.akiip.incidentintelligenceservice.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** One entry of an incident's timeline (table incident_event). */
public record IncidentEvent(UUID id, UUID incidentId, String type, String actor, String message,
                            Map<String, Object> data, Instant at) {

    public static final String ALERT_FIRING = "ALERT_FIRING";
    public static final String ALERT_RESOLVED = "ALERT_RESOLVED";
    public static final String STATUS_CHANGED = "STATUS_CHANGED";
    public static final String NOTE = "NOTE";
    public static final String BRIEFING = "BRIEFING";
    public static final String POSTMORTEM_DRAFT = "POSTMORTEM_DRAFT";
    public static final String UPDATED = "UPDATED";

    public IncidentEvent {
        data = data == null ? Map.of() : Map.copyOf(data);
    }
}
