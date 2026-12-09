package com.akiip.incidentintelligenceservice.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Body of an Alertmanager webhook (version 4), the fields AKIIP uses.
 * https://prometheus.io/docs/alerting/latest/configuration/#webhook_config
 */
public record AlertmanagerPayload(String version, String status, String receiver, String externalURL, List<Alert> alerts) {

    public AlertmanagerPayload {
        alerts = alerts == null ? List.of() : List.copyOf(alerts);
    }

    public record Alert(String status, Map<String, String> labels, Map<String, String> annotations, Instant startsAt,
                        Instant endsAt, String generatorURL, String fingerprint) {

        public Alert {
            labels = labels == null ? Map.of() : Map.copyOf(labels);
            annotations = annotations == null ? Map.of() : Map.copyOf(annotations);
        }

        public boolean firing() {
            return !"resolved".equalsIgnoreCase(status);
        }
    }
}
