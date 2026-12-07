package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.SectionBuilder;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

/**
 * .txt / .log / .json / .yaml: one section with the whole text. JSON and YAML stay as-is on
 * purpose: the chunker (Day 7) splits OpenAPI specs one operation per chunk, which needs the original.
 */
@Component
class PlainTextParser implements FormatParser {

    @Override
    public Set<String> mimeTypes() {
        return Set.of("text/plain", "application/json", "application/yaml");
    }

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        return new SectionBuilder().text(FormatParser.readUtf8(content)).build("plain-text", null);
    }
}
