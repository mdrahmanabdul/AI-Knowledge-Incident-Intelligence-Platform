package com.akiip.query.application.answer;

import com.akiip.query.application.search.SearchResultItem;
import com.akiip.query.domain.answer.SourceChunk;
import com.akiip.query.domain.search.ChunkHit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Turns ranked search results into the numbered sources of the prompt (Day 13).
 *
 * <ul>
 *   <li><b>Small-to-big.</b> Search matches small CHILD chunks (precise); the LLM reads the PARENT around the
 *       match (complete steps, surrounding context). Two children of the same parent become one source.</li>
 *   <li><b>Token budget.</b> Sources are added best first until {@code contextTokenBudget} is used. A parent
 *       longer than {@code maxSourceTokens} is replaced by the child itself.</li>
 *   <li><b>Numbering.</b> Sources are numbered 1..n in rank order; "[n]" in the answer refers to them.</li>
 * </ul>
 * Pure logic, no I/O: the chunk details are looked up before and passed in.
 */
public final class ContextAssembler {

    static final int SNIPPET_CHARS = 300;

    private ContextAssembler() {
    }

    /**
     * @param results      search results, best first
     * @param chunks       details of every result chunk and of their parents, by id (missing = not found)
     * @param maxSources   most sources to return
     */
    public static List<NumberedSource> assemble(List<SearchResultItem> results, Map<UUID, SourceChunk> chunks,
                                                int maxSources, int tokenBudget, int maxSourceTokens) {
        List<NumberedSource> sources = new ArrayList<>();
        Set<UUID> usedContext = new HashSet<>();
        int used = 0;
        for (SearchResultItem result : results) {
            if (sources.size() >= maxSources) {
                break;
            }
            ChunkHit hit = result.hit().chunk();
            SourceChunk matched = chunks.get(hit.chunkId());
            SourceChunk parent = hit.parentChunkId() == null ? null : chunks.get(hit.parentChunkId());

            SourceChunk context = matched;
            String text = textOf(hit.sectionPath(), hit.content());
            if (parent != null && estimateTokens(parent.content()) <= maxSourceTokens) {
                context = parent;
                text = textOf(parent.sectionPath(), parent.content());
            }
            UUID contextId = context == null ? hit.chunkId() : context.id();
            if (!usedContext.add(contextId)) {
                continue;   // a sibling already brought this parent
            }
            int tokens = estimateTokens(text);
            if (used + tokens > tokenBudget) {
                if (!sources.isEmpty()) {
                    continue;   // a smaller, lower-ranked source may still fit
                }
                text = truncate(text, tokenBudget);   // the best source always goes in, shortened if needed
                tokens = estimateTokens(text);
            }
            used += tokens;
            sources.add(new NumberedSource(sources.size() + 1, hit.chunkId(), contextId, hit.documentId(), hit.title(),
                    hit.docType(), hit.sectionPath(),
                    matched == null ? null : matched.versionNo(),
                    matched == null ? null : matched.pageNo(),
                    matched == null ? null : matched.uri(),
                    text, snippet(hit.content()), result.rerankScore(), tokens));
        }
        return List.copyOf(sources);
    }

    /** About 4 characters per token for English text: a deliberately simple, slightly high estimate. */
    public static int estimateTokens(String text) {
        return text == null ? 0 : (text.length() + 3) / 4;
    }

    static String snippet(String content) {
        String flat = content == null ? "" : content.replaceAll("\\s+", " ").strip();
        return flat.length() <= SNIPPET_CHARS ? flat : flat.substring(0, SNIPPET_CHARS - 1).strip() + "…";
    }

    private static String textOf(String sectionPath, String content) {
        return sectionPath == null || sectionPath.isBlank() ? content : sectionPath + "\n" + content;
    }

    private static String truncate(String text, int tokens) {
        int chars = Math.max(0, tokens * 4 - 1);
        return text.length() <= chars ? text : text.substring(0, chars) + "…";
    }
}
