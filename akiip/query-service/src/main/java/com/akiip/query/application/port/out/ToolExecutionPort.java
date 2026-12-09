package com.akiip.query.application.port.out;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * PORT (Day 25): tool-execution-service, called with the user's token. query-service never talks to MCP servers
 * itself: every tool call goes through the service that checks permissions, risk tiers and approvals.
 */
public interface ToolExecutionPort {

    record ToolInfo(String name, String title, String description, int riskTier, Map<String, Object> inputSchema) {
    }

    /** Tools the user may use. Empty if the tool service is not configured or not reachable. */
    List<ToolInfo> tools();

    /**
     * @param status     SUCCEEDED / FAILED (tier 0 runs at once) or PENDING_CONFIRMATION (tier 1-2: the user decides)
     * @param resultText what the tool returned (tier 0)
     */
    record ActionResult(UUID id, String tool, Map<String, Object> arguments, int riskTier, String status,
                        String resultText, String error) {
    }

    ActionResult propose(String tool, Map<String, Object> arguments, String reason, UUID conversationId);
}
