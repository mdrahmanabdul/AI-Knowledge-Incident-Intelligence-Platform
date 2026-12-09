package com.akiip.query;

import com.akiip.query.application.port.out.QueryEmbeddingPort;
import com.akiip.query.application.port.out.RerankPort;
import com.akiip.query.application.port.out.RerankUnavailableException;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Replaces Ollama (query embeddings) and the TEI reranker in Spring tests. Both can be "switched off"
 * to test how search degrades. Tests that switch one off must switch it back on (see @AfterEach).
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeSearchModelsConfig {

    @Bean
    @Primary
    FakeQueryEmbeddings fakeQueryEmbeddings() {
        return new FakeQueryEmbeddings();
    }

    @Bean
    @Primary
    FakeReranker fakeReranker() {
        return new FakeReranker();
    }

    public static class FakeQueryEmbeddings implements QueryEmbeddingPort {
        public volatile boolean down;

        @Override
        public float[] embedQuery(String query) {
            if (down) {
                throw new IllegalStateException("Connection refused: localhost:11434");
            }
            return FakeEmbeddings.embed(query);
        }
    }

    /** Score = share of the query's words (3+ letters) that appear in the text: 0..1. */
    public static class FakeReranker implements RerankPort {
        public volatile boolean down;

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public List<Double> score(String query, List<String> texts) {
            if (down) {
                throw new RerankUnavailableException("Reranker unavailable: not reachable at http://localhost:8089");
            }
            Set<String> queryWords = words(query);
            return texts.stream().map(text -> {
                Set<String> common = new HashSet<>(queryWords);
                common.retainAll(words(text));
                return queryWords.isEmpty() ? 0.0 : (double) common.size() / queryWords.size();
            }).toList();
        }

        private static Set<String> words(String text) {
            Set<String> words = new HashSet<>();
            for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
                if (word.length() >= 3) {
                    words.add(word);
                }
            }
            return words;
        }
    }
}
