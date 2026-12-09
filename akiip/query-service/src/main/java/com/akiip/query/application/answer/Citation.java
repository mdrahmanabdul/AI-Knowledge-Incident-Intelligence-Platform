package com.akiip.query.application.answer;

import java.util.UUID;

/**
 * A source the answer actually cites ("[n]" appears in the answer).
 *
 * @param verified true if the sentences citing it are supported by its text (Day 14 CitationVerifier)
 * @param support  best share (0..1) of a citing sentence's words found in the source
 */
public record Citation(int n, UUID chunkId, UUID documentId, String title, String docType, String section,
                       Integer versionNo, Integer pageNo, String uri, String snippet, Double rerankScore,
                       boolean verified, double support) {

    static Citation of(NumberedSource source, boolean verified, double support) {
        return new Citation(source.n(), source.chunkId(), source.documentId(), source.title(), source.docType(),
                source.section(), source.versionNo(), source.pageNo(), source.uri(), source.snippet(),
                source.rerankScore(), verified, Math.round(support * 100) / 100.0);
    }
}
