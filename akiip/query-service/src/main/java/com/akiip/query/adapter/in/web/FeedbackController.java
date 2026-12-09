package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.query.application.conversation.ConversationService;
import com.akiip.query.application.conversation.Feedback;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * POST /api/v1/messages/{messageId}/feedback (Day 16)
 * <pre>{ "rating": "DOWN", "reasons": ["BAD_CITATION", "OUTDATED"], "comment": "Step 3 was removed in v4" }</pre>
 * Only the owner of the conversation can rate its answers; rating again replaces the earlier rating.
 */
@RestController
@RequestMapping("/api/v1/messages")
class FeedbackController {

    private final ConversationService conversations;

    FeedbackController(ConversationService conversations) {
        this.conversations = conversations;
    }

    @PostMapping("/{messageId}/feedback")
    Feedback feedback(@PathVariable UUID messageId, @RequestBody FeedbackRequest request, CurrentUser user) {
        return conversations.feedback(user, messageId, request.rating(), request.reasons(), request.comment());
    }

    public record FeedbackRequest(String rating, List<String> reasons, String comment) {
    }
}
