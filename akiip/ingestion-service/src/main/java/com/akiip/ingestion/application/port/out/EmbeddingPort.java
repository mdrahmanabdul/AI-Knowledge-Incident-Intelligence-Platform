package com.akiip.ingestion.application.port.out;

import java.util.List;

/**
 * Turns texts into vectors. Implemented with Spring AI (local Ollama nomic-embed-text today;
 * Bedrock or a TEI server later, by configuration only).
 */
public interface EmbeddingPort {

    /** Stored with every vector, and part of the cache key: vectors of different models never mix. */
    String modelName();

    /** Embeds document chunks (adds the model's "document" instruction prefix if it needs one). Same order as the input. */
    List<float[]> embedDocuments(List<String> texts);
}
