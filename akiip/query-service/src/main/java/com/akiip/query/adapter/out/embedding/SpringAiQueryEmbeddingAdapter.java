package com.akiip.query.adapter.out.embedding;

import com.akiip.query.application.port.out.QueryEmbeddingPort;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * {@link QueryEmbeddingPort} on Spring AI's {@link EmbeddingModel} (Ollama nomic-embed-text, chosen in
 * application.properties). nomic-embed-text expects "search_query: " in front of questions and
 * "search_document: " in front of documents (ingestion-service adds that one); mixing them up
 * noticeably lowers vector-search quality.
 */
@Component
class SpringAiQueryEmbeddingAdapter implements QueryEmbeddingPort {

    private final EmbeddingModel embeddingModel;
    private final String queryPrefix;

    SpringAiQueryEmbeddingAdapter(EmbeddingModel embeddingModel,
                                  @Value("${akiip.embedding.query-prefix:}") String queryPrefix) {
        this.embeddingModel = embeddingModel;
        this.queryPrefix = queryPrefix.isBlank() ? "" : queryPrefix.strip() + " ";
    }

    @Override
    public float[] embedQuery(String query) {
        float[] vector = embeddingModel.embed(queryPrefix + query);
        if (vector.length != DIMENSIONS) {
            throw new IllegalStateException("The embedding model returned " + vector.length + " dimensions, but "
                    + "chunk vectors have " + DIMENSIONS + ". Questions must use the same model as the documents.");
        }
        return vector;
    }
}
