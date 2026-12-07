package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.SectionBuilder;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;

/**
 * Markdown with flexmark: walk the top-level blocks; "#" headings open sections, every other block
 * (paragraph, list, code fence, table) is kept as its original Markdown text.
 */
@Component
class MarkdownParser implements FormatParser {

    private final Parser markdown = Parser.builder().build();

    @Override
    public Set<String> mimeTypes() {
        return Set.of("text/markdown");
    }

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        Document document = markdown.parse(FormatParser.readUtf8(content));
        SectionBuilder sections = new SectionBuilder();
        for (Node block = document.getFirstChild(); block != null; block = block.getNext()) {
            if (block instanceof Heading heading) {
                sections.heading(heading.getLevel(), heading.getText().toString());
            } else {
                sections.text(block.getChars().toString());
            }
        }
        return sections.build("flexmark", null);
    }
}
