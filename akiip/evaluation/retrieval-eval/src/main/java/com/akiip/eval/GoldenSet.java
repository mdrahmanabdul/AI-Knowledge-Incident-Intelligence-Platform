package com.akiip.eval;

import java.util.List;

/**
 * A golden set: questions with the documents that answer them (evaluation/golden-sets/*.json).
 *
 * @param questions every question; {@code answerable=false} ones must make the system abstain
 */
public record GoldenSet(String name, String description, List<Question> questions) {

    /**
     * @param expectedDocuments titles of documents that answer the question (any of them counts as a hit)
     * @param expectedFacts     words or numbers a correct answer contains (case-insensitive)
     * @param answerable        false = nothing in the corpus answers it; default true
     */
    public record Question(String id, String question, List<String> expectedDocuments, List<String> expectedFacts,
                           Boolean answerable, List<String> tags) {

        public Question {
            expectedDocuments = expectedDocuments == null ? List.of() : List.copyOf(expectedDocuments);
            expectedFacts = expectedFacts == null ? List.of() : List.copyOf(expectedFacts);
            tags = tags == null ? List.of() : List.copyOf(tags);
        }

        public boolean isAnswerable() {
            return answerable == null || answerable;
        }
    }
}
