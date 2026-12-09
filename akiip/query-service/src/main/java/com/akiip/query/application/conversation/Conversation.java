package com.akiip.query.application.conversation;

import java.time.Instant;
import java.util.UUID;

/** A chat thread of one user (Day 15). */
public record Conversation(UUID id, UUID tenantId, String userSubject, String title, UUID incidentId,
                           Instant createdAt, Instant updatedAt, int messageCount) {
}
