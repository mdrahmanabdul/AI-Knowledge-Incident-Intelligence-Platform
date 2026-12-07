package com.akiip.ingestion;

import com.akiip.ingestion.adapter.out.persistence.ChunkEmbeddingEntity;
import com.akiip.ingestion.application.port.out.EmbeddingPort;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Replaces Ollama in pipeline tests: no model download, fast, and the same text always gets the
 * same vector. It records every text it embeds, so tests can prove the cache skipped unchanged chunks.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeEmbeddingTestConfig {

    public static final String MODEL = "fake-embedding-768";

    @Bean
    @Primary
    RecordingEmbeddingPort fakeEmbeddingPort() {
        return new RecordingEmbeddingPort();
    }

    public static class RecordingEmbeddingPort implements EmbeddingPort {

        private final List<String> embeddedTexts = Collections.synchronizedList(new ArrayList<>());

        @Override
        public String modelName() {
            return MODEL;
        }

        @Override
        public List<float[]> embedDocuments(List<String> texts) {
            embeddedTexts.addAll(texts);
            List<float[]> vectors = new ArrayList<>();
            for (String text : texts) {
                Random random = new Random(text.hashCode());
                float[] vector = new float[ChunkEmbeddingEntity.DIMENSIONS];
                for (int i = 0; i < vector.length; i++) {
                    vector[i] = random.nextFloat() - 0.5f;
                }
                vectors.add(vector);
            }
            return vectors;
        }

        public List<String> embeddedTexts() {
            synchronized (embeddedTexts) {
                return List.copyOf(embeddedTexts);
            }
        }
    }
}
