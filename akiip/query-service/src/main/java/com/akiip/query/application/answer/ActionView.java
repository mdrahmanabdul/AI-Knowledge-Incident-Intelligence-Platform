package com.akiip.query.application.answer;

import java.util.Map;
import java.util.UUID;

/**
 * A tool action taken or proposed while answering (Day 25).
 *
 * @param status SUCCEEDED / FAILED for read-only tools (run at once); PENDING_CONFIRMATION for tools that change
 *               something: the user confirms it (POST /api/v1/actions/{id}/confirm on tool-execution-service)
 */
public record ActionView(UUID actionId, String tool, Map<String, Object> arguments, int riskTier, String status,
                         String summary) {
}
