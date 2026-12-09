package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.query.application.answer.AnswerListener;
import com.akiip.query.application.conversation.Conversation;
import com.akiip.query.application.conversation.ConversationService;
import com.akiip.query.application.conversation.StoredMessage;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * Conversations (Days 15-16).
 * <pre>
 * POST /api/v1/conversations                    {"title": "..."} (optional)          -> 201 conversation
 * GET  /api/v1/conversations?limit=20           my conversations, most recent first
 * GET  /api/v1/conversations/{id}               the conversation with all its messages
 * POST /api/v1/conversations/{id}/messages      {"content": "...", "docTypes": [...]}
 *      Accept: application/json      -> the whole answer at once
 *      Accept: text/event-stream     -> Server-Sent Events: status, sources, token..., done (or error)
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/conversations")
class ConversationController {

    private final ConversationService conversations;
    private final Executor streamingExecutor;
    private final Duration streamTimeout;

    ConversationController(ConversationService conversations,
                           @Qualifier("streamingExecutor") Executor streamingExecutor,
                           @Value("${akiip.streaming.timeout:180s}") Duration streamTimeout) {
        this.conversations = conversations;
        this.streamingExecutor = streamingExecutor;
        this.streamTimeout = streamTimeout;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ConversationSummary create(@RequestBody(required = false) CreateRequest request, CurrentUser user) {
        Conversation conversation = conversations.create(user, request == null ? null : request.title(),
                request == null ? null : request.incidentId());
        return ConversationSummary.of(conversation);
    }

    @GetMapping
    List<ConversationSummary> list(@RequestParam(defaultValue = "20") int limit, CurrentUser user) {
        return conversations.list(user, limit).stream().map(ConversationSummary::of).toList();
    }

    @GetMapping("/{id}")
    ConversationDetail get(@PathVariable UUID id, CurrentUser user) {
        ConversationService.ConversationView view = conversations.get(user, id);
        return new ConversationDetail(ConversationSummary.of(view.conversation()), view.messages());
    }

    /** Whole answer as JSON (Day 15). */
    @PostMapping(path = "/{id}/messages", produces = MediaType.APPLICATION_JSON_VALUE)
    AnswerResponse ask(@PathVariable UUID id, @RequestBody AskRequest request, CurrentUser user) {
        ConversationService.Asked asked = conversations.ask(user, id, request.content(), docTypes(request),
                Boolean.TRUE.equals(request.allowTools()), AnswerListener.NONE);
        return AnswerResponse.from(asked.outcome(), asked.assistantMessageId());
    }

    /**
     * Streamed answer (Day 16). The conversation is checked before the stream starts, so a wrong id is still a
     * normal 404. After that, problems arrive as an "error" event. The text of "token" events is the raw model
     * output; "done" carries the final answer (citations of unknown sources removed, personal data redacted),
     * which the client should show in place of the streamed text.
     */
    @PostMapping(path = "/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter askStreaming(@PathVariable UUID id, @RequestBody AskRequest request, CurrentUser user) {
        conversations.get(user, id);   // 404 before streaming starts
        SseEmitter emitter = new SseEmitter(streamTimeout.toMillis());
        SseAnswerListener listener = new SseAnswerListener(emitter);
        // the worker thread gets the caller's security context: the LLM gateway call forwards the user's token (Day 20)
        streamingExecutor.execute(new org.springframework.security.concurrent.DelegatingSecurityContextRunnable(() -> {
            try {
                ConversationService.Asked asked = conversations.ask(user, id, request.content(), docTypes(request),
                        Boolean.TRUE.equals(request.allowTools()), listener);
                listener.send("done", AnswerResponse.from(asked.outcome(), asked.assistantMessageId()));
            } catch (RuntimeException e) {
                listener.error(e);
            } finally {
                emitter.complete();
            }
        }));
        return emitter;
    }

    private static Set<String> docTypes(AskRequest request) {
        return request.docTypes() == null ? null : new LinkedHashSet<>(request.docTypes());
    }

    public record CreateRequest(String title, UUID incidentId) {
    }

    public record AskRequest(String content, List<String> docTypes, Boolean allowTools) {
    }

    public record ConversationSummary(UUID id, String title, UUID incidentId, Instant createdAt, Instant updatedAt,
                                      int messageCount) {
        static ConversationSummary of(Conversation c) {
            return new ConversationSummary(c.id(), c.title(), c.incidentId(), c.createdAt(), c.updatedAt(),
                    c.messageCount());
        }
    }

    public record ConversationDetail(ConversationSummary conversation, List<StoredMessage> messages) {
    }
}
