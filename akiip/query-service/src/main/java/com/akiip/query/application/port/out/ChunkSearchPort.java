package com.akiip.query.application.port.out;

import com.akiip.query.domain.search.ChunkHit;
import com.akiip.query.domain.search.SearchFilter;

import java.util.List;

/**
 * PORT: the two ways of finding chunks (Day 10). Implemented with PostgreSQL full-text search and
 * pgvector; a later OpenSearch adapter could implement the same interface.
 * Both only return current CHILD/SUMMARY chunks of ACTIVE documents of the filter's tenant.
 */
public interface ChunkSearchPort {

    /** Chunks containing the words of the query, best match first. */
    List<ChunkHit> keywordSearch(SearchFilter filter, String query, int limit);

    /** Chunks whose embedding is closest to the query's embedding, closest first. */
    List<ChunkHit> vectorSearch(SearchFilter filter, float[] queryVector, int limit);
}
