package com.akiip.query.application.search;

import com.akiip.query.domain.search.SearchMode;

import java.util.Set;

/**
 * A search request, as received from the API.
 *
 * @param query    the user's question or keywords (required)
 * @param docTypes only these document types; null or empty = all
 * @param mode     HYBRID (default), KEYWORD or VECTOR
 * @param rerank   null = rerank if the reranker is enabled; false = return the fused order (Day 11)
 * @param limit    how many results to return; null = 8 when reranking, otherwise all fused candidates (50)
 */
public record SearchCommand(String query, Set<String> docTypes, SearchMode mode, Boolean rerank, Integer limit) {
}
