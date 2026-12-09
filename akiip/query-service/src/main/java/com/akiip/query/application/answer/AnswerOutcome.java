package com.akiip.query.application.answer;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Everything a grounded answer produced (Days 13-14).
 *
 * @param retrievalLogId    the retrieval_log row of the search behind this answer
 * @param question          the question as searched and sent to the LLM: after PII redaction
 * @param answer            the answer text with [n] citations; the "not found" message if abstained
 * @param abstained         true if no answer was written (see abstainReason)
 * @param citations         the sources the answer cites, in order of n
 * @param sources           every source given to the LLM (cited or not)
 * @param groundedness      0..1: share of the answer's statements supported by their cited sources (Day 14)
 * @param confidence        HIGH / MEDIUM / LOW, or NONE when abstained (Day 14)
 * @param warnings          degraded behaviour and removed citations the caller should know about
 * @param timingsMs         milliseconds per step: search, context, generate, verify
 * @param actions           Day 25: tool actions run (read-only) or proposed (to confirm) for this answer
 */
public record AnswerOutcome(UUID retrievalLogId, String question, String answer, boolean abstained,
                            AbstainReason abstainReason, List<Citation> citations, List<NumberedSource> sources,
                            double groundedness, Confidence confidence, boolean reranked, Double topScore,
                            String model, Integer promptTokens, Integer completionTokens, List<String> warnings,
                            Map<String, Long> timingsMs, long latencyMs, List<ActionView> actions) {

    public AnswerOutcome {
        actions = actions == null ? List.of() : List.copyOf(actions);
    }
}
