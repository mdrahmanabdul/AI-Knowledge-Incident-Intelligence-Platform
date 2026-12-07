package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.SectionBuilder;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PDF with PDFBox, page by page (every section knows its page number, so answers can cite "p. 4").
 * Headings come from the PDF's bookmarks (outline) when it has them: a bookmark pointing at a page
 * starts a new section there. PDFs without bookmarks get one heading-less section per page;
 * smarter heading detection (font sizes) can come later.
 */
@Component
class PdfParser implements FormatParser {

    private record Bookmark(int level, String title) {
    }

    @Override
    public Set<String> mimeTypes() {
        return Set.of("application/pdf");
    }

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        // Loader throws an IOException for anything that is not a readable PDF (the DLQ test relies on it).
        try (PDDocument pdf = Loader.loadPDF(content.readAllBytes())) {
            Map<Integer, List<Bookmark>> bookmarksByPage = bookmarksByPage(pdf);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);   // reading order for multi-column layouts

            SectionBuilder sections = new SectionBuilder();
            int pageCount = pdf.getNumberOfPages();
            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                sections.page(page);
                for (Bookmark bookmark : bookmarksByPage.getOrDefault(page, List.of())) {
                    sections.heading(bookmark.level(), bookmark.title());
                }
                sections.text(stripper.getText(pdf));
            }
            return sections.build("pdfbox", pageCount);
        }
    }

    private static Map<Integer, List<Bookmark>> bookmarksByPage(PDDocument pdf) throws IOException {
        Map<Integer, List<Bookmark>> result = new HashMap<>();
        PDDocumentOutline outline = pdf.getDocumentCatalog().getDocumentOutline();
        if (outline != null) {
            collect(outline, 1, pdf, result);
        }
        return result;
    }

    private static void collect(PDOutlineNode node, int level, PDDocument pdf,
                                Map<Integer, List<Bookmark>> result) throws IOException {
        for (PDOutlineItem item : node.children()) {
            PDPage target = item.findDestinationPage(pdf);
            if (target != null && item.getTitle() != null) {
                int pageIndex = pdf.getPages().indexOf(target);
                if (pageIndex >= 0) {
                    result.computeIfAbsent(pageIndex + 1, key -> new ArrayList<>())
                            .add(new Bookmark(level, item.getTitle()));
                }
            }
            collect(item, level + 1, pdf, result);
        }
    }
}
