package com.akiip.toolexecutionservice.application;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A tool of the catalogue (table tool). */
public record Tool(UUID id, UUID tenantId, String name, String serverUrl, String title, String description,
                   Map<String, Object> inputSchema, boolean readOnly, boolean destructive, int riskTier,
                   boolean enabled, Set<String> allowedGroups, Set<String> approverGroups, Instant syncedAt) {

    public Tool {
        inputSchema = inputSchema == null ? Map.of() : Map.copyOf(inputSchema);
        allowedGroups = allowedGroups == null ? Set.of() : Set.copyOf(allowedGroups);
        approverGroups = approverGroups == null ? Set.of() : Set.copyOf(approverGroups);
    }

    public boolean usableBy(Set<String> groups) {
        return allowedGroups.isEmpty() || allowedGroups.stream().anyMatch(groups::contains);
    }

    public boolean approvableBy(Set<String> groups) {
        return approverGroups.stream().anyMatch(groups::contains);
    }
}
