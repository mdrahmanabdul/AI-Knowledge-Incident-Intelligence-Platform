package com.akiip.incidentintelligenceservice.domain;

import java.util.Locale;

/** Severity levels of the on-call handbook: SEV1 = payments failing for many customers ... SEV4 = cosmetic. */
public enum Severity {
    SEV1, SEV2, SEV3, SEV4;

    /** From an Alertmanager "severity" label: critical -> SEV1, page -> SEV2, warning/ticket -> SEV3, info -> SEV4. */
    public static Severity fromAlertLabel(String label) {
        if (label == null) {
            return SEV3;
        }
        return switch (label.strip().toLowerCase(Locale.ROOT)) {
            case "critical", "sev1", "p1" -> SEV1;
            case "page", "high", "error", "sev2", "p2" -> SEV2;
            case "info", "none", "sev4", "p4" -> SEV4;
            default -> SEV3;
        };
    }

    public static Severity parse(String value) {
        try {
            return value == null ? null : valueOf(value.strip().toUpperCase(Locale.ROOT).replace("-", ""));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown severity '" + value + "'. Allowed: SEV1, SEV2, SEV3, SEV4.");
        }
    }
}
