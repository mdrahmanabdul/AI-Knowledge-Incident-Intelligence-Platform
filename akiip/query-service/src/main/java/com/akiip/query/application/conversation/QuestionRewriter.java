package com.akiip.query.application.conversation;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.query.application.port.out.LlmPort;
import com.akiip.query.application.port.out.LlmRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Turns a follow-up question into a standalone one (Day 15), so search finds the right chunks:
 * <pre>
 *   User:      How do I fix UPI switch timeouts?
 *   Assistant: Restart the upi-switch-adapter pods one at a time [1] ...
 *   User:      what if that doesn't help?
 *   -> "What should I do if restarting the upi-switch-adapter pods does not fix UPI switch timeouts?"
 * </pre>
 * The history is redacted before it is sent (same PII rules as everywhere). If the model fails or returns
 * something unusable, the original question is searched: a worse search is better than no answer.
 */
@Component
public class QuestionRewriter {

    private static final Logger log = LoggerFactory.getLogger(QuestionRewriter.class);

    static final String SYSTEM_PROMPT = """
            You rewrite the last question of a conversation so that it can be understood without the conversation.
            Replace words like "it", "that", "this error" with what they refer to.
            Keep every service name, error code, command and number exactly as written.
            If the question is already understandable on its own, return it unchanged.
            Reply with the rewritten question only: no explanation, no quotes.""";

    private static final int MAX_TURN_CHARS = 500;

    private final LlmPort llm;
    private final PiiRedactor redactor;

    public QuestionRewriter(LlmPort llm, PiiRedactor redactor) {
        this.llm = llm;
        this.redactor = redactor;
    }

    /** @param history earlier messages of the conversation, oldest first (without the new question) */
    public String standalone(List<StoredMessage> history, String question) {
        if (history.stream().noneMatch(m -> m.role() == StoredMessage.Role.USER)) {
            return question;
        }
        StringBuilder prompt = new StringBuilder("Conversation:\n");
        for (StoredMessage message : history) {
            String text = message.role() == StoredMessage.Role.ASSISTANT && message.abstained()
                    ? "(no answer found)"
                    : message.content().replaceAll("\\[\\d+(?:,\\s*\\d+)*]", "");
            prompt.append(message.role() == StoredMessage.Role.USER ? "User: " : "Assistant: ")
                    .append(shorten(redactor.redact(text).text())).append('\n');
        }
        prompt.append("\nLast question: ").append(redactor.redact(question).text())
                .append("\n\nStandalone question:");
        try {
            String rewritten = clean(llm.generate(new LlmRequest("REWRITE", SYSTEM_PROMPT,
                    List.of(com.akiip.query.application.port.out.LlmMessage.user(prompt.toString())), 0.0, 150)).text());
            if (rewritten.isBlank() || rewritten.length() > Math.max(300, question.length() * 4)) {
                return question;
            }
            log.info("Follow-up rewritten as a standalone question");
            return rewritten;
        } catch (RuntimeException e) {
            log.warn("Rewriting the follow-up failed, searching the original question: {}", e.toString());
            return question;
        }
    }

    static String clean(String text) {
        if (text == null) {
            return "";
        }
        String line = text.strip().lines().filter(l -> !l.isBlank()).findFirst().orElse("").strip();
        line = line.replaceFirst("(?i)^(standalone question|rewritten question|question)\\s*:\\s*", "");
        if (line.length() >= 2 && (line.startsWith("\"") && line.endsWith("\"") || line.startsWith("'") && line.endsWith("'"))) {
            line = line.substring(1, line.length() - 1);
        }
        return line.strip();
    }

    private static String shorten(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() <= MAX_TURN_CHARS ? flat : flat.substring(0, MAX_TURN_CHARS) + "…";
    }
}
