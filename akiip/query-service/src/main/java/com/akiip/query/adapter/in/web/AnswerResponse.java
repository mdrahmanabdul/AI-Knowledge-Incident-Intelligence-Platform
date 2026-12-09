package com.akiip.query.adapter.in.web;

import com.akiip.query.application.answer.AnswerOutcome;
import com.akiip.query.application.answer.Citation;
import com.akiip.query.application.answer.NumberedSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * JSON of a grounded answer (Days 13-16). {@code sources} lists everything the model read; {@code citations}
 * only what the answer cites, with {@code verified} from the Day 14 check.
 */
public record AnswerResponse(UUID messageId, String question, String answer, boolean abstained, String abstainReason,
                             String confidence, double groundedness, List<Citation> citations,
                             List<SourceView> sources, boolean reranked, Double topScore, UUID retrievalLogId,
                             String model, Usage usage, List<String> warnings, Map<String, Long> timingsMs,
                             long latencyMs, List<com.akiip.query.application.answer.ActionView> actions) {

    public record Usage(Integer promptTokens, Integer completionTokens) {
    }

    /** A source without its full text (the UI fetches /api/v1/chunks/{chunkId} for the preview). */
    public record SourceView(int n, UUID chunkId, UUID documentId, String title, String docType, String section,
                             Integer versionNo, Integer pageNo, String uri, String snippet, Double rerankScore) {

        static SourceView of(NumberedSource s) {
            return new SourceView(s.n(), s.chunkId(), s.documentId(), s.title(), s.docType(), s.section(),
                    s.versionNo(), s.pageNo(), s.uri(), s.snippet(), s.rerankScore());
        }
    }

    public static AnswerResponse from(AnswerOutcome o, UUID messageId) {
        return new AnswerResponse(messageId, o.question(), o.answer(), o.abstained(),
                o.abstainReason() == null ? null : o.abstainReason().name(), o.confidence().name(), o.groundedness(),
                o.citations(), o.sources().stream().map(SourceView::of).toList(), o.reranked(), o.topScore(),
                o.retrievalLogId(), o.model(), new Usage(o.promptTokens(), o.completionTokens()), o.warnings(),
                o.timingsMs(), o.latencyMs(), o.actions());
    }
}
