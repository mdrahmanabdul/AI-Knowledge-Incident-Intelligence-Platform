package com.akiip.toolexecutionservice.application;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** A requested tool call and where it is in its lifecycle (table tool_action). */
public record Action(UUID id, UUID tenantId, String toolName, Map<String, Object> arguments, String reason, int riskTier,
                     Status status, String requestedBy, String requesterSubject, String idempotencyKey, UUID incidentId,
                     UUID conversationId, Instant confirmedAt, String decidedBy, Instant decidedAt,
                     String decisionComment, String executedBy, Instant executedAt, Map<String, Object> result,
                     String resultText, String error, Instant expiresAt, Instant createdAt) {

    public enum Status {
        PENDING_CONFIRMATION, PENDING_APPROVAL, APPROVED, EXECUTING, SUCCEEDED, FAILED, REJECTED, CANCELLED, EXPIRED;

        public boolean pending() {
            return this == PENDING_CONFIRMATION || this == PENDING_APPROVAL;
        }
    }

    public Action {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
    }

    Action with(Status status) {
        return new Action(id, tenantId, toolName, arguments, reason, riskTier, status, requestedBy, requesterSubject,
                idempotencyKey, incidentId, conversationId, confirmedAt, decidedBy, decidedAt, decisionComment,
                executedBy, executedAt, result, resultText, error, expiresAt, createdAt);
    }
}
