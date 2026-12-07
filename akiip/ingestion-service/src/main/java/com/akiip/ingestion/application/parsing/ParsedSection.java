package com.akiip.ingestion.application.parsing;

import java.util.List;

/**
 * One heading-delimited piece of a document, e.g. everything under "Diagnosis > Step 2".
 * The chunker (Day 7) splits sections further; keeping the heading path lets every chunk
 * say where it came from ("Runbook > Diagnosis > Step 2"), which makes citations useful.
 *
 * @param ordinal     position in the document, starting at 0
 * @param headingPath headings above this text, outermost first; empty for text before the first heading
 * @param level       depth of the last heading (1 = top level), 0 if there is no heading
 * @param pageNo      page where this section's text starts (PDF only), otherwise null
 * @param text        the section's text, paragraphs separated by blank lines
 */
public record ParsedSection(int ordinal, List<String> headingPath, int level, Integer pageNo, String text) {

    public ParsedSection {
        headingPath = List.copyOf(headingPath);
    }
}
