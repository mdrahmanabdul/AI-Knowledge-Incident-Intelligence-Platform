package com.akiip.ingestion.application.chunking;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits text into pieces of {@code minTokens..maxTokens} tokens, cutting at the most natural
 * boundary available:
 *
 * <pre>
 * blank line (paragraph)  ->  line break  ->  sentence end  ->  ; or ,  ->  space  ->  hard cut
 * </pre>
 *
 * 1. Break the text into "atoms" no bigger than maxTokens, trying the coarsest separator first and
 *    only going finer for the parts that are still too big ("recursive").
 * 2. Pack atoms greedily into chunks of at most maxTokens.
 * 3. If the last chunk is smaller than minTokens, move atoms from the chunk before it so both
 *    end up reasonably sized (a 30-token tail chunk is useless for search).
 *
 * Separators stay attached to the atom before them, so joining all chunks gives back the text.
 */
public final class RecursiveTextSplitter {

    private static final String[] SEPARATORS = {"\n\n", "\n", ". ", "? ", "! ", "; ", ", ", " "};

    public List<String> split(String text, int minTokens, int maxTokens) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> atoms = atoms(text, maxTokens, 0);
        List<List<String>> groups = pack(atoms, maxTokens);
        rebalanceTail(groups, minTokens, maxTokens);

        List<String> chunks = new ArrayList<>();
        for (List<String> group : groups) {
            String chunk = String.join("", group).strip();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
        }
        return chunks;
    }

    private List<String> atoms(String text, int maxTokens, int separatorIndex) {
        if (TokenCounter.count(text) <= maxTokens) {
            return List.of(text);
        }
        if (separatorIndex == SEPARATORS.length) {
            return hardSplit(text, maxTokens);
        }
        List<String> parts = splitKeepingSeparator(text, SEPARATORS[separatorIndex]);
        List<String> atoms = new ArrayList<>();
        for (String part : parts) {
            atoms.addAll(atoms(part, maxTokens, separatorIndex + 1));
        }
        return atoms;
    }

    private static List<String> splitKeepingSeparator(String text, String separator) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int index;
        while ((index = text.indexOf(separator, start)) >= 0) {
            parts.add(text.substring(start, index + separator.length()));
            start = index + separator.length();
        }
        if (start < text.length()) {
            parts.add(text.substring(start));
        }
        return parts;
    }

    /** Last resort for a "word" longer than a whole chunk (base64, minified JSON): cut by characters. */
    private static List<String> hardSplit(String text, int maxTokens) {
        List<String> pieces = new ArrayList<>();
        for (int start = 0; start < text.length(); start += maxTokens) {
            pieces.add(text.substring(start, Math.min(text.length(), start + maxTokens)));   // 1 char <= 1 token
        }
        return pieces;
    }

    private static List<List<String>> pack(List<String> atoms, int maxTokens) {
        List<List<String>> groups = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentTokens = 0;
        for (String atom : atoms) {
            int tokens = TokenCounter.count(atom);
            if (!current.isEmpty() && currentTokens + tokens > maxTokens) {
                groups.add(current);
                current = new ArrayList<>();
                currentTokens = 0;
            }
            current.add(atom);
            currentTokens += tokens;
        }
        if (!current.isEmpty()) {
            groups.add(current);
        }
        return groups;
    }

    private static void rebalanceTail(List<List<String>> groups, int minTokens, int maxTokens) {
        if (groups.size() < 2) {
            return;
        }
        List<String> previous = groups.get(groups.size() - 2);
        List<String> last = groups.getLast();
        while (tokens(last) < minTokens && previous.size() > 1) {
            String moved = previous.getLast();
            int movedTokens = TokenCounter.count(moved);
            if (tokens(previous) - movedTokens < minTokens || tokens(last) + movedTokens > maxTokens) {
                break;
            }
            previous.removeLast();
            last.addFirst(moved);
        }
    }

    private static int tokens(List<String> atoms) {
        int sum = 0;
        for (String atom : atoms) {
            sum += TokenCounter.count(atom);
        }
        return sum;
    }
}
