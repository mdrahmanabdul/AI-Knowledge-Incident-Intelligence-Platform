package com.akiip.ingestion.application.chunking;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Estimates how many model tokens a text uses, without loading a real tokenizer.
 * Rule: every word costs ceil(length / 4) tokens, every punctuation mark 1 token.
 * That slightly OVER-estimates for plain English compared with BPE/SentencePiece tokenizers,
 * which is the safe direction: chunks never come out bigger than the embedding model allows.
 * (Day 8 can swap in the embedding model's exact tokenizer if we need precision.)
 */
public final class TokenCounter {

    private static final Pattern PIECE = Pattern.compile("[\\p{L}\\p{N}_]+|[^\\s\\p{L}\\p{N}_]");

    private TokenCounter() {
    }

    public static int count(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int tokens = 0;
        Matcher matcher = PIECE.matcher(text);
        while (matcher.find()) {
            int length = matcher.end() - matcher.start();
            char first = text.charAt(matcher.start());
            boolean word = Character.isLetterOrDigit(first) || first == '_';
            tokens += word ? (length + 3) / 4 : 1;
        }
        return tokens;
    }
}
