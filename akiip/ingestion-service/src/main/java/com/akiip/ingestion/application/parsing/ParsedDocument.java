package com.akiip.ingestion.application.parsing;

import java.util.List;

/**
 * What a parser extracts from a file: plain text organised into heading sections.
 *
 * @param parser    which parser produced it (pdfbox, poi-docx, flexmark, jsoup, plain-text)
 * @param pageCount number of pages for PDFs, null for formats without pages
 */
public record ParsedDocument(String parser, Integer pageCount, List<ParsedSection> sections) {

    public ParsedDocument {
        sections = List.copyOf(sections);
    }

    public int totalCharacters() {
        return sections.stream().mapToInt(section -> section.text().length()).sum();
    }
}
