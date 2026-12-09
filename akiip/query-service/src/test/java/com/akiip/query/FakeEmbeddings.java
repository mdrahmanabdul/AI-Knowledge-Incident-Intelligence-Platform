package com.akiip.query;

import java.util.Locale;

/**
 * Test stand-in for nomic-embed-text: a "bag of words" vector. Every word adds 1 to one of 768
 * positions (chosen by its hash), then the vector is scaled to length 1. Texts sharing words get
 * a high cosine similarity, texts without common words a low one. Good enough to test that vector
 * search returns the nearest chunks and applies its filters, without running Ollama.
 */
public final class FakeEmbeddings {

    public static final int DIMENSIONS = 768;

    private FakeEmbeddings() {
    }

    public static float[] embed(String text) {
        float[] vector = new float[DIMENSIONS];
        for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.length() >= 3) {
                vector[Math.floorMod(word.hashCode(), DIMENSIONS)] += 1f;
            }
        }
        double length = 0;
        for (float value : vector) {
            length += value * value;
        }
        if (length == 0) {
            vector[0] = 1f;
            return vector;
        }
        float scale = (float) (1 / Math.sqrt(length));
        for (int i = 0; i < vector.length; i++) {
            vector[i] *= scale;
        }
        return vector;
    }

    /** pgvector text form, for INSERTs in tests. */
    public static String literal(String text) {
        float[] vector = embed(text);
        StringBuilder literal = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            literal.append(i == 0 ? "" : ",").append(vector[i]);
        }
        return literal.append(']').toString();
    }
}
