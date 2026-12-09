package com.akiip.query.domain.search;

/**
 * Which retrieval methods a search runs.
 * <ul>
 *   <li>HYBRID (default): keyword AND vector search, rankings fused with Reciprocal Rank Fusion</li>
 *   <li>KEYWORD: PostgreSQL full-text search only (exact words, error codes)</li>
 *   <li>VECTOR: pgvector similarity only (meaning, paraphrases)</li>
 * </ul>
 * KEYWORD and VECTOR exist to compare the methods and to debug; the product uses HYBRID.
 */
public enum SearchMode {
    HYBRID,
    KEYWORD,
    VECTOR;

    public boolean usesKeyword() {
        return this != VECTOR;
    }

    public boolean usesVector() {
        return this != KEYWORD;
    }
}
