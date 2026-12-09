package com.akiip.query.application.conversation;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A thumbs up/down on an answer (Day 16). One per user per message; rating again replaces it. */
public record Feedback(UUID messageId, String userSubject, Rating rating, List<String> reasons, String comment,
                       Instant createdAt) {

    public enum Rating { UP, DOWN }

    /** Reason codes the UI offers. They feed the quality dashboard (Day 26) and the golden set (Day 18). */
    public static final Set<String> REASONS = Set.of("HELPFUL", "WRONG", "INCOMPLETE", "OUTDATED", "BAD_CITATION",
            "NOT_RELEVANT", "TOO_LONG", "SHOULD_HAVE_ABSTAINED", "SHOULD_HAVE_ANSWERED", "OTHER");
}
