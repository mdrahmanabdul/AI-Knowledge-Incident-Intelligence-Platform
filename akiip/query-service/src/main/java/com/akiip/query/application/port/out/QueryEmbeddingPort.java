package com.akiip.query.application.port.out;

/**
 * PORT: turns a question into a vector in the same space as the stored chunk vectors.
 * Must use the same model as ingestion-service (nomic-embed-text, 768 dimensions).
 */
public interface QueryEmbeddingPort {

    int DIMENSIONS = 768;   // chunk_embedding.embedding is vector(768) (migration V3)

    /** @throws RuntimeException if the embedding model is not reachable */
    float[] embedQuery(String query);
}
