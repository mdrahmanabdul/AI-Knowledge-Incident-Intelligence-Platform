package com.akiip.commons.llm;

import java.util.regex.Pattern;

/**
 * Removes {@code <think>...</think>} blocks from a STREAM of text pieces (Day 16; shared since Day 20 by
 * query-service and llm-gateway-service).
 *
 * <p>With a complete answer a regex does it ({@link #stripThinking}). When streaming, a tag
 * can be split over two pieces ("&lt;thi" + "nk&gt;"), so the filter holds back the few characters that could be
 * the start of a tag until the next piece shows what they are. Leading blank lines of the answer are dropped
 * too (Qwen3 sends "&lt;think&gt;\n\n&lt;/think&gt;\n\n" before the answer even with /no_think).
 * Not thread-safe: one instance per stream.
 */
public final class ThinkFilter {

    /** Reasoning models (Qwen3, DeepSeek-R1) may put their private reasoning in front of the answer. */
    private static final Pattern THINK_BLOCK = Pattern.compile("(?s)<think>.*?</think>");

    /** Removes complete think blocks from a whole answer (non-streaming). */
    public static String stripThinking(String answer) {
        return answer == null ? null : THINK_BLOCK.matcher(answer).replaceAll("").strip();
    }

    private static final String OPEN = "<think>";
    private static final String CLOSE = "</think>";

    private final StringBuilder pending = new StringBuilder();
    private boolean inThink;
    private boolean emittedAny;

    /** @return the text that can be shown now (possibly empty) */
    public String accept(String piece) {
        if (piece != null) {
            pending.append(piece);
        }
        StringBuilder out = new StringBuilder();
        while (true) {
            if (inThink) {
                int end = pending.indexOf(CLOSE);
                if (end < 0) {
                    // keep only what could be the start of "</think>"
                    int keep = Math.min(pending.length(), CLOSE.length() - 1);
                    pending.delete(0, pending.length() - keep);
                    break;
                }
                pending.delete(0, end + CLOSE.length());
                inThink = false;
            } else {
                int start = pending.indexOf(OPEN);
                if (start >= 0) {
                    out.append(pending, 0, start);
                    pending.delete(0, start + OPEN.length());
                    inThink = true;
                    continue;
                }
                int safe = pending.length() - partialTagLength();
                out.append(pending, 0, safe);
                pending.delete(0, safe);
                break;
            }
        }
        return visible(out);
    }

    /** End of stream: whatever is held back is plain text (an unfinished think block is dropped). */
    public String finish() {
        String rest = inThink ? "" : pending.toString();
        pending.setLength(0);
        return visible(new StringBuilder(rest));
    }

    /** How many trailing characters of {@code pending} could be the beginning of "&lt;think&gt;". */
    private int partialTagLength() {
        for (int length = Math.min(OPEN.length() - 1, pending.length()); length > 0; length--) {
            if (OPEN.startsWith(pending.substring(pending.length() - length))) {
                return length;
            }
        }
        return 0;
    }

    private String visible(StringBuilder out) {
        if (!emittedAny) {
            int i = 0;
            while (i < out.length() && Character.isWhitespace(out.charAt(i))) {
                i++;
            }
            out.delete(0, i);
            if (!out.isEmpty()) {
                emittedAny = true;
            }
        }
        return out.toString();
    }
}
