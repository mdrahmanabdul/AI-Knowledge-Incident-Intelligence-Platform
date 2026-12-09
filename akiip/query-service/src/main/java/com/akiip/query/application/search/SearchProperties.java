package com.akiip.query.application.search;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * akiip.search.* in application.properties (explained there).
 *
 * @param candidates     results taken from each method, and kept after fusion (50)
 * @param rrfK           Reciprocal Rank Fusion constant (60)
 * @param finalResults   results returned after reranking (8)
 * @param hnswEfSearch   pgvector hnsw.ef_search; must be at least {@code candidates}
 * @param maxQueryLength longest accepted query in characters
 * @param abstainBelow   best rerank score under which the search abstains (0..1)
 */
@ConfigurationProperties(prefix = "akiip.search")
public record SearchProperties(@DefaultValue("50") int candidates,
                               @DefaultValue("60") int rrfK,
                               @DefaultValue("8") int finalResults,
                               @DefaultValue("100") int hnswEfSearch,
                               @DefaultValue("2000") int maxQueryLength,
                               @DefaultValue("0.10") double abstainBelow) {

    public SearchProperties {
        if (candidates < 1 || candidates > 200) {
            throw new IllegalArgumentException("akiip.search.candidates must be 1..200, was " + candidates);
        }
        if (finalResults < 1 || finalResults > candidates) {
            throw new IllegalArgumentException("akiip.search.final-results must be 1.." + candidates);
        }
        if (hnswEfSearch < candidates || hnswEfSearch > 1000) {
            throw new IllegalArgumentException(
                    "akiip.search.hnsw-ef-search must be between candidates (" + candidates + ") and 1000");
        }
        if (rrfK < 1) {
            throw new IllegalArgumentException("akiip.search.rrf-k must be at least 1");
        }
        if (abstainBelow < 0 || abstainBelow > 1) {
            throw new IllegalArgumentException("akiip.search.abstain-below must be between 0 and 1");
        }
    }
}
