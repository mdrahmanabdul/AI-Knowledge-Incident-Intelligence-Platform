package com.akiip.ingestion.application.chunking;

import com.akiip.ingestion.application.parsing.ParsedDocumentFile;
import com.akiip.ingestion.application.parsing.ParsedSection;
import com.akiip.ingestion.domain.ChunkLevel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Turns a parsed document into chunks ("small-to-big" retrieval):
 *
 * <pre>
 * section "Runbook > Diagnosis"          (heading-aware: a chunk never spans two sections)
 *   PARENT 0  (up to 1200 tokens)        what the LLM reads as context
 *     CHILD 0  (200-400 tokens)          what search matches against
 *     CHILD 1
 *   PARENT 1  (if the section is long)
 *     CHILD 2 ...
 * </pre>
 *
 * Search matches small, focused children (precise), then hands the LLM the whole parent (enough
 * context to answer). OpenAPI specs are chunked per operation instead ({@link OpenApiChunker}).
 * Same input -> same output, so chunk ids stay stable when an event is processed twice.
 */
@Component
public class DocumentChunker {

    private final RecursiveTextSplitter splitter = new RecursiveTextSplitter();
    private final OpenApiChunker openApi;
    private final int childMinTokens;
    private final int childMaxTokens;
    private final int parentMinTokens;
    private final int parentMaxTokens;

    public DocumentChunker(JsonMapper json,
                           @Value("${akiip.chunking.child-min-tokens:200}") int childMinTokens,
                           @Value("${akiip.chunking.child-max-tokens:400}") int childMaxTokens,
                           @Value("${akiip.chunking.parent-min-tokens:400}") int parentMinTokens,
                           @Value("${akiip.chunking.parent-max-tokens:1200}") int parentMaxTokens) {
        this.openApi = new OpenApiChunker(json);
        this.childMinTokens = childMinTokens;
        this.childMaxTokens = childMaxTokens;
        this.parentMinTokens = parentMinTokens;
        this.parentMaxTokens = parentMaxTokens;
    }

    public List<ChunkDraft> chunk(ParsedDocumentFile document) {
        if (isJsonOrYaml(document.mimeType())) {
            String wholeText = document.sections().stream().map(ParsedSection::text)
                    .collect(Collectors.joining("\n"));
            Optional<List<ChunkDraft>> apiChunks = openApi.tryChunk(document.mimeType(), document.title(), wholeText);
            if (apiChunks.isPresent()) {
                return apiChunks.get();
            }
        }
        return chunkSections(document.sections());
    }

    private List<ChunkDraft> chunkSections(List<ParsedSection> sections) {
        List<ChunkDraft> chunks = new ArrayList<>();
        int parentOrdinal = 0;
        int childOrdinal = 0;
        for (ParsedSection section : sections) {
            for (String parentText : splitter.split(section.text(), parentMinTokens, parentMaxTokens)) {
                chunks.add(new ChunkDraft(ChunkLevel.PARENT, parentOrdinal, null, section.headingPath(),
                        section.pageNo(), parentText, TokenCounter.count(parentText),
                        ChunkMetadataExtractor.extract(parentText)));
                for (String childText : splitter.split(parentText, childMinTokens, childMaxTokens)) {
                    chunks.add(new ChunkDraft(ChunkLevel.CHILD, childOrdinal++, parentOrdinal, section.headingPath(),
                            section.pageNo(), childText, TokenCounter.count(childText),
                            ChunkMetadataExtractor.extract(childText)));
                }
                parentOrdinal++;
            }
        }
        return chunks;
    }

    private static boolean isJsonOrYaml(String mimeType) {
        return "application/json".equals(mimeType) || "application/yaml".equals(mimeType);
    }
}
