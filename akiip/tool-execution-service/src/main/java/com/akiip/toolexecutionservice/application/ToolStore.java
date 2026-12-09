package com.akiip.toolexecutionservice.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** PORT: the tool catalogue and the actions (tables tool and tool_action, migration V10). */
public interface ToolStore {

    List<Tool> tools(UUID tenantId);

    Optional<Tool> tool(UUID tenantId, String name);

    /** Inserts a new tool, or refreshes the description/schema/annotations of a known one (admin settings kept). */
    void upsertFromServer(Tool tool);

    /** Day 26: admin settings of a tool. */
    void updateSettings(UUID tenantId, String name, boolean enabled, int riskTier, java.util.Set<String> allowedGroups,
                        java.util.Set<String> approverGroups);

    void insert(Action action);

    void update(Action action);

    Optional<Action> action(UUID tenantId, UUID id);

    Optional<Action> byIdempotencyKey(UUID tenantId, String requesterSubject, String key);

    List<Action> actions(UUID tenantId, Action.Status status, int limit);

    /** Pending actions whose deadline passed. */
    List<Action> expired(Instant now);
}
