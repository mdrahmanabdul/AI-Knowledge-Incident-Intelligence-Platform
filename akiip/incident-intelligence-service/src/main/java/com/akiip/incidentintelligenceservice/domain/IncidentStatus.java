package com.akiip.incidentintelligenceservice.domain;

import java.util.Locale;

/** TRIGGERED -> ACKNOWLEDGED -> MITIGATED -> RESOLVED. A resolved incident can be reopened (back to TRIGGERED). */
public enum IncidentStatus {
    TRIGGERED, ACKNOWLEDGED, MITIGATED, RESOLVED;

    public static IncidentStatus parse(String value) {
        try {
            return value == null ? null : valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown status '" + value
                    + "'. Allowed: TRIGGERED, ACKNOWLEDGED, MITIGATED, RESOLVED.");
        }
    }
}
