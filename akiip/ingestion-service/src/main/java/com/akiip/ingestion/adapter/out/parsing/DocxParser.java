package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.SectionBuilder;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Word (.docx) with Apache POI: paragraphs styled "Heading 1".."Heading 9" open sections
 * (Word's built-in heading styles), other paragraphs are text, each table row becomes "a | b | c".
 */
@Component
class DocxParser implements FormatParser {

    private static final Pattern HEADING_STYLE = Pattern.compile("(?i)^heading\\s*([1-9])$");

    @Override
    public Set<String> mimeTypes() {
        return Set.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    }

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        try (XWPFDocument docx = new XWPFDocument(content)) {
            SectionBuilder sections = new SectionBuilder();
            for (IBodyElement element : docx.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    int level = headingLevel(docx, paragraph);
                    if (level > 0) {
                        sections.heading(level, paragraph.getText());
                    } else {
                        sections.text(paragraph.getText());
                    }
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        sections.text(row.getTableCells().stream()
                                .map(XWPFTableCell::getText)
                                .map(String::strip)
                                .collect(Collectors.joining(" | ")));
                    }
                }
            }
            return sections.build("poi-docx", null);
        }
    }

    /** 1-9 for heading paragraphs, 0 for normal text. Checks the style id ("Heading2") and name ("heading 2"). */
    private static int headingLevel(XWPFDocument docx, XWPFParagraph paragraph) {
        String styleId = paragraph.getStyle();
        if (styleId == null) {
            return 0;
        }
        String styleName = styleId;
        XWPFStyles styles = docx.getStyles();
        if (styles != null) {
            XWPFStyle style = styles.getStyle(styleId);
            if (style != null && style.getName() != null) {
                styleName = style.getName();
            }
        }
        for (String name : new String[]{styleName, styleId}) {
            Matcher matcher = HEADING_STYLE.matcher(name.strip());
            if (matcher.matches()) {
                return Integer.parseInt(matcher.group(1));
            }
        }
        // Word's "Title" style is the document title: treat it as a top-level heading
        return styleName.strip().equalsIgnoreCase("title") || styleId.strip().equalsIgnoreCase("title") ? 1 : 0;
    }
}
