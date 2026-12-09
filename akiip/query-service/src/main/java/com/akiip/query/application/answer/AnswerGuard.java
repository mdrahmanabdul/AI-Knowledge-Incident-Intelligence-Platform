package com.akiip.query.application.answer;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.query.application.guard.InjectionDetector;
import com.akiip.query.application.guard.GuardProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Guardrails around answer generation (Day 19), three checkpoints:
 * <ol>
 *   <li><b>Input</b>: a question that tries to override the assistant's rules ("ignore previous instructions",
 *       "reveal your system prompt") is refused before anything is searched or sent to the model.</li>
 *   <li><b>Retrieved content</b> (indirect prompt injection): a source whose text contains instructions aimed at
 *       an AI model is left out of the prompt, and the caller is told which one.</li>
 *   <li><b>Output</b>: the answer goes through the same PII/secret redactor as documents, in case the model
 *       produced a card number, e-mail or token that was not in the (already redacted) sources.</li>
 * </ol>
 */
@Component
public class AnswerGuard {

    private static final Logger log = LoggerFactory.getLogger(AnswerGuard.class);

    public static final String BLOCKED_MESSAGE = "I can't help with that request: it asks me to ignore or reveal "
            + "my instructions. Ask a question about your runbooks, incidents or APIs instead.";

    private final InjectionDetector detector;
    private final PiiRedactor redactor;
    private final GuardProperties properties;

    public AnswerGuard(InjectionDetector detector, PiiRedactor redactor, GuardProperties properties) {
        this.detector = detector;
        this.redactor = redactor;
        this.properties = properties;
    }

    public record Verdict(boolean blocked, String message, List<String> matched) {
    }

    public record Filtered(List<NumberedSource> sources, List<String> warnings) {
    }

    public Verdict checkQuestion(String question) {
        if (!properties.enabled() || question == null) {
            return new Verdict(false, null, List.of());
        }
        List<String> matched = detector.findInstructions(question);
        if (!matched.isEmpty() && properties.blockInjectedQuestions()) {
            log.warn("Question blocked by the input guardrail, matched {}", matched);
            return new Verdict(true, BLOCKED_MESSAGE, matched);
        }
        return new Verdict(false, null, matched);
    }

    /** Removes sources containing instructions for the model and renumbers the rest 1..n. */
    public Filtered filterSources(List<NumberedSource> sources) {
        if (!properties.enabled() || !properties.filterInjectedSources()) {
            return new Filtered(sources, List.of());
        }
        List<NumberedSource> kept = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (NumberedSource source : sources) {
            List<String> matched = detector.findInstructions(source.text());
            if (!matched.isEmpty()) {
                log.warn("Source '{}' (chunk {}) left out: contains instructions aimed at the model {}",
                        source.title(), source.chunkId(), matched);
                warnings.add("Source '" + source.title() + "' was left out because it contains text that looks like "
                        + "instructions to an AI model (possible prompt injection).");
                continue;
            }
            kept.add(new NumberedSource(kept.size() + 1, source.chunkId(), source.contextChunkId(), source.documentId(),
                    source.title(), source.docType(), source.section(), source.versionNo(), source.pageNo(),
                    source.uri(), source.text(), source.snippet(), source.rerankScore(), source.tokens()));
        }
        return new Filtered(List.copyOf(kept), List.copyOf(warnings));
    }

    public String cleanAnswer(String answer) {
        if (!properties.enabled() || answer == null) {
            return answer;
        }
        return redactor.redact(answer).text();
    }
}
