package com.akiip.query.application.conversation;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.commons.security.CurrentUser;
import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.query.application.answer.AnswerCommand;
import com.akiip.query.application.answer.AnswerListener;
import com.akiip.query.application.answer.AnswerOutcome;
import com.akiip.query.application.answer.AnswerService;
import com.akiip.query.application.search.InvalidSearchRequestException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Conversations (Days 15-16): multi-turn chat on top of grounded answers.
 * <pre>
 *  new question -> save USER message
 *               -> rewrite into a standalone question using the last turns (QuestionRewriter)
 *               -> AnswerService (search, sources, LLM, citations; streamed when the client listens)
 *               -> save ASSISTANT message with citations, confidence, retrieval_log id
 * </pre>
 * Only the owner can read or continue a conversation; anyone else gets 404.
 */
@Service
public class ConversationService {

    static final int HISTORY_MESSAGES = 6;          // 3 question/answer turns are enough to resolve "it"
    static final int MAX_TITLE = 80;
    static final String DEFAULT_TITLE = "New conversation";

    private final ConversationPort conversations;
    private final AnswerService answers;
    private final QuestionRewriter rewriter;
    private final PiiRedactor redactor;

    public ConversationService(ConversationPort conversations, AnswerService answers, QuestionRewriter rewriter,
                               PiiRedactor redactor) {
        this.conversations = conversations;
        this.answers = answers;
        this.rewriter = rewriter;
        this.redactor = redactor;
    }

    public Conversation create(CurrentUser user, String title, UUID incidentId) {
        Instant now = Instant.now();
        Conversation conversation = new Conversation(UUID.randomUUID(), user.tenantId(), user.subject(),
                title == null || title.isBlank() ? DEFAULT_TITLE : shorten(title.strip()), incidentId, now, now, 0);
        conversations.create(conversation);
        return conversation;
    }

    public List<Conversation> list(CurrentUser user, int limit) {
        return conversations.list(user.tenantId(), user.subject(), Math.max(1, Math.min(limit, 100)));
    }

    public ConversationView get(CurrentUser user, UUID conversationId) {
        Conversation conversation = owned(user, conversationId);
        return new ConversationView(conversation, conversations.messages(conversationId, 500));
    }

    /** The result of one question in a conversation. */
    public record Asked(UUID userMessageId, UUID assistantMessageId, String standaloneQuestion, AnswerOutcome outcome) {
    }

    public record ConversationView(Conversation conversation, List<StoredMessage> messages) {
    }

    public Asked ask(CurrentUser user, UUID conversationId, String content, Set<String> docTypes,
                     AnswerListener listener) {
        return ask(user, conversationId, content, docTypes, false, listener);
    }

    public Asked ask(CurrentUser user, UUID conversationId, String content, Set<String> docTypes, boolean allowTools,
                     AnswerListener listener) {
        if (content == null || content.isBlank()) {
            throw new InvalidSearchRequestException("'content' must not be empty.");
        }
        Conversation conversation = owned(user, conversationId);
        List<StoredMessage> history = conversations.messages(conversationId, HISTORY_MESSAGES);

        StoredMessage question = StoredMessage.user(UUID.randomUUID(), conversationId, content.strip());
        conversations.save(user.tenantId(), question);

        String standalone = question.content();
        if (!history.isEmpty()) {
            listener.stage("rewriting");
            standalone = rewriter.standalone(history, question.content());
        }
        AnswerOutcome outcome = answers.answer(user, new AnswerCommand(standalone, docTypes, null, allowTools,
                conversationId), listener);

        StoredMessage answer = new StoredMessage(UUID.randomUUID(), conversationId, StoredMessage.Role.ASSISTANT,
                outcome.answer(), outcome.question(), outcome.retrievalLogId(), outcome.abstained(),
                outcome.abstainReason() == null ? null : outcome.abstainReason().name(), outcome.confidence().name(),
                outcome.groundedness(), outcome.citations(), outcome.warnings(), outcome.model(),
                outcome.promptTokens(), outcome.completionTokens(), (int) outcome.latencyMs(), Instant.now());
        conversations.save(user.tenantId(), answer);
        boolean firstQuestion = history.isEmpty() && DEFAULT_TITLE.equals(conversation.title());
        // the title is shown in the conversation list: redacted, like everything searched
        conversations.touch(conversationId, firstQuestion ? shorten(redactor.redact(question.content()).text()) : null);
        return new Asked(question.id(), answer.id(), outcome.question(), outcome);
    }

    public Feedback feedback(CurrentUser user, UUID messageId, String rating, List<String> reasons, String comment) {
        ConversationPort.MessageInConversation found = conversations.findMessage(user.tenantId(), messageId)
                .filter(m -> m.conversation().userSubject().equals(user.subject()))
                .orElseThrow(() -> new ResourceNotFoundException("Message", messageId));
        if (found.message().role() != StoredMessage.Role.ASSISTANT) {
            throw new InvalidSearchRequestException("Feedback can only be given on answers (ASSISTANT messages).");
        }
        Feedback.Rating parsedRating;
        try {
            parsedRating = Feedback.Rating.valueOf(rating == null ? "" : rating.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidSearchRequestException("'rating' must be UP or DOWN.");
        }
        List<String> parsedReasons = new ArrayList<>();
        for (String reason : reasons == null ? List.<String>of() : reasons) {
            String code = reason == null ? "" : reason.strip().toUpperCase(Locale.ROOT);
            if (!Feedback.REASONS.contains(code)) {
                throw new InvalidSearchRequestException("Unknown reason '" + reason + "'. Allowed: "
                        + Feedback.REASONS.stream().sorted().toList());
            }
            if (!parsedReasons.contains(code)) {
                parsedReasons.add(code);
            }
        }
        if (comment != null && comment.length() > 2000) {
            throw new InvalidSearchRequestException("'comment' is longer than 2000 characters.");
        }
        Feedback feedback = new Feedback(messageId, user.subject(), parsedRating, parsedReasons,
                comment == null || comment.isBlank() ? null : redactor.redact(comment.strip()).text(), Instant.now());
        conversations.saveFeedback(user.tenantId(), feedback);
        return feedback;
    }

    private Conversation owned(CurrentUser user, UUID conversationId) {
        return conversations.find(user.tenantId(), conversationId)
                .filter(c -> c.userSubject().equals(user.subject()))
                .orElseThrow(() -> new ResourceNotFoundException("Conversation", conversationId));
    }

    private static String shorten(String text) {
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() <= MAX_TITLE ? flat : flat.substring(0, MAX_TITLE - 1) + "…";
    }
}
