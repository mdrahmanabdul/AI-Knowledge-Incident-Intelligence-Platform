package com.akiip.ingestion;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Builds real PDF and DOCX files in memory, so tests don't need binary fixture files in git. */
public final class TestDocuments {

    private TestDocuments() {
    }

    /**
     * A 2-page PDF with bookmarks "Introduction" (page 1) and "Resolution" (page 2).
     * {@code marker} is printed on page 2 so each test's PDF has unique content (= unique SHA-256).
     */
    public static byte[] runbookPdf(String marker) {
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page1 = page(pdf, "UPI switch timeout runbook", "Symptoms: payments time out after 30 seconds.");
            PDPage page2 = page(pdf, "Resolution", "Restart the switch adapter. Ref " + marker);

            PDDocumentOutline outline = new PDDocumentOutline();
            outline.addLast(bookmark("Introduction", page1));
            outline.addLast(bookmark("Resolution", page2));
            pdf.getDocumentCatalog().setDocumentOutline(outline);

            pdf.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A DOCX with Heading 1 "Overview", Heading 2 "Details", body text and a 2x2 table. */
    public static byte[] designDocx() {
        try (XWPFDocument docx = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            paragraph(docx, "Heading1", "Overview");
            paragraph(docx, null, "The settlement service batches RuPay transactions.");
            paragraph(docx, "Heading2", "Details");
            paragraph(docx, null, "Batches close every 15 minutes.");
            XWPFTable table = docx.createTable(2, 2);
            table.getRow(0).getCell(0).setText("Field");
            table.getRow(0).getCell(1).setText("Value");
            table.getRow(1).getCell(0).setText("cutoff");
            table.getRow(1).getCell(1).setText("23:00");
            docx.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static PDPage page(PDDocument pdf, String title, String body) throws IOException {
        PDPage page = new PDPage();
        pdf.addPage(page);
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
            content.beginText();
            content.setFont(font, 16);
            content.newLineAtOffset(72, 720);
            content.showText(title);
            content.setFont(font, 11);
            content.newLineAtOffset(0, -24);
            content.showText(body);
            content.endText();
        }
        return page;
    }

    private static PDOutlineItem bookmark(String title, PDPage page) {
        PDOutlineItem item = new PDOutlineItem();
        item.setTitle(title);
        item.setDestination(page);
        return item;
    }

    private static void paragraph(XWPFDocument docx, String style, String text) {
        XWPFParagraph paragraph = docx.createParagraph();
        if (style != null) {
            paragraph.setStyle(style);
        }
        paragraph.createRun().setText(text);
    }
}
