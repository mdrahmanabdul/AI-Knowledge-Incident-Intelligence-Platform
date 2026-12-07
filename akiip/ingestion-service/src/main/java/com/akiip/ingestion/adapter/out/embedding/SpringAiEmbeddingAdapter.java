package com.akiip.ingestion.adapter.out.embedding;

import com.akiip.ingestion.adapter.out.persistence.ChunkEmbeddingEntity;
import com.akiip.ingestion.application.port.out.EmbeddingPort;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link EmbeddingPort} on Spring AI's {@link EmbeddingModel} (auto-configured for Ollama by
 * spring-ai-starter-model-ollama; the model is chosen in application.properties).
 *
 * nomic-embed-text was trained with task prefixes: documents must start with "search_document: "
 * and questions with "search_query: ". Ollama does not add them, so we do (configured without the
 * trailing space, which editors like to strip; we add it). Leave the prefix empty for models
 * without prefixes (e.g. bge-m3).
 */
@Component
class SpringAiEmbeddingAdapter implements EmbeddingPort {

    private final EmbeddingModel embeddingModel;
    private final String modelName;
    private final String documentPrefix;

    SpringAiEmbeddingAdapter(EmbeddingModel embeddingModel,
                             @Value("${akiip.embedding.model-name}") String modelName,
                             @Value("${akiip.embedding.document-prefix:}") String documentPrefix) {
        this.embeddingModel = embeddingModel;
        this.modelName = modelName;
        this.documentPrefix = documentPrefix.isBlank() ? "" : documentPrefix.strip() + " ";
    }

    @Override
    public String modelName() {
        return modelName;
    }

    @Override
    public List<float[]> embedDocuments(List<String> texts) {
        List<String> inputs = new ArrayList<>(texts.size());
        for (String text : texts) {
            inputs.add(documentPrefix + text);
        }
        List<float[]> vectors = embeddingModel.embed(inputs);   // one HTTP call to Ollama for the whole batch
        if (vectors.size() != texts.size()) {
            throw new IllegalStateException("Asked for " + texts.size() + " embeddings, got " + vectors.size());
        }
        for (float[] vector : vectors) {
            if (vector.length != ChunkEmbeddingEntity.DIMENSIONS) {
                throw new IllegalStateException("Model '" + modelName + "' returned " + vector.length
                        + " dimensions, but the database column is vector(" + ChunkEmbeddingEntity.DIMENSIONS
                        + "). Use a " + ChunkEmbeddingEntity.DIMENSIONS + "-dimension model or add a migration.");
            }
        }
        return vectors;
    }
}
