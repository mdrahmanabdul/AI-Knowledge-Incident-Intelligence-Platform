package com.akiip.ingestion.application.parsing;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Turns a stream of "heading" and "text" calls into {@link ParsedSection}s. Every parser walks
 * its format (Markdown AST, HTML elements, DOCX paragraphs, PDF pages) and calls this.
 *
 * <pre>
 * heading(1, "Runbook")        path = [Runbook]
 * text("intro")
 * heading(2, "Diagnosis")      path = [Runbook, Diagnosis]
 * text("check logs")
 * heading(2, "Escalation")     same level replaces "Diagnosis": [Runbook, Escalation]
 * </pre>
 */
public final class SectionBuilder {

    private record Heading(int level, String title) {
    }

    private final Deque<Heading> headings = new ArrayDeque<>();
    private final List<ParsedSection> sections = new ArrayList<>();
    private final StringBuilder text = new StringBuilder();
    private Integer currentPage;
    private Integer sectionStartPage;

    /** PDF parsers call this before the text of each page. */
    public SectionBuilder page(int pageNo) {
        this.currentPage = pageNo;
        return this;
    }

    /** Starts a new section. Deeper headings nest; same-or-higher level ones replace. */
    public SectionBuilder heading(int level, String title) {
        String clean = normalizeHeading(title);
        if (clean.isEmpty()) {
            return this;
        }
        flush();
        while (!headings.isEmpty() && headings.peekLast().level() >= level) {
            headings.removeLast();
        }
        headings.addLast(new Heading(level, clean));
        return this;
    }

    /** Adds a block of text (paragraph, list item, table row, page) to the current section. */
    public SectionBuilder text(String block) {
        if (block == null) {
            return this;
        }
        String clean = block.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (clean.isEmpty()) {
            return this;
        }
        if (text.isEmpty()) {
            sectionStartPage = currentPage;
        } else {
            text.append("\n\n");
        }
        text.append(clean);
        return this;
    }

    public ParsedDocument build(String parser, Integer pageCount) {
        flush();
        return new ParsedDocument(parser, pageCount, sections);
    }

    private void flush() {
        if (text.isEmpty()) {
            return;   // a heading directly followed by another heading has no text of its own
        }
        List<String> path = headings.stream().map(Heading::title).toList();
        int level = headings.isEmpty() ? 0 : headings.peekLast().level();
        sections.add(new ParsedSection(sections.size(), path, level, sectionStartPage, text.toString()));
        text.setLength(0);
        sectionStartPage = null;
    }

    private static String normalizeHeading(String title) {
        return title == null ? "" : title.replaceAll("\\s+", " ").strip();
    }
}
