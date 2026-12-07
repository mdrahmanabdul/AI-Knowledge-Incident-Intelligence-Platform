package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.SectionBuilder;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * HTML with jsoup (e.g. Confluence exports): h1-h6 open sections; paragraphs, list items,
 * code blocks and table rows become text blocks. Scripts, styles and page chrome are dropped.
 */
@Component
class HtmlParser implements FormatParser {

    private static final String BLOCKS =
            "h1, h2, h3, h4, h5, h6, p, li, pre, blockquote, tr, dt, dd, figcaption, caption";
    private static final String NOISE = "script, style, noscript, template, nav, header, footer";

    @Override
    public Set<String> mimeTypes() {
        return Set.of("text/html");
    }

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        Document html = Jsoup.parse(FormatParser.readUtf8(content));
        html.select(NOISE).remove();

        SectionBuilder sections = new SectionBuilder();
        Elements blocks = html.body().select(BLOCKS);        // document order
        for (Element block : blocks) {
            if (hasBlockAncestor(block)) {
                continue;   // e.g. a <p> inside an <li>: the <li> already includes its text
            }
            String tag = block.normalName();
            if (tag.length() == 2 && tag.charAt(0) == 'h' && Character.isDigit(tag.charAt(1))) {
                sections.heading(tag.charAt(1) - '0', block.text());
            } else if (tag.equals("pre")) {
                sections.text(block.wholeText());               // keep line breaks in code
            } else if (tag.equals("tr")) {
                sections.text(block.children().stream()
                        .map(Element::text)
                        .collect(Collectors.joining(" | ")));
            } else {
                sections.text(block.text());
            }
        }
        return sections.build("jsoup", null);
    }

    private static boolean hasBlockAncestor(Element element) {
        for (Element parent = element.parent(); parent != null; parent = parent.parent()) {
            if (parent.is(BLOCKS)) {
                return true;
            }
        }
        return false;
    }
}
