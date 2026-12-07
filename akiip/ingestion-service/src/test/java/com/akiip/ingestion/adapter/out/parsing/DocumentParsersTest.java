package com.akiip.ingestion.adapter.out.parsing;

import com.akiip.ingestion.TestDocuments;
import com.akiip.ingestion.application.parsing.ParsedDocument;
import com.akiip.ingestion.application.parsing.ParsedSection;
import com.akiip.ingestion.application.parsing.UnparseableDocumentException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Plain unit tests: no Spring, no Docker. Each format must come out as heading sections. */
class DocumentParsersTest {

    private final DocumentParsers parsers = new DocumentParsers(List.of(
            new PdfParser(), new DocxParser(), new MarkdownParser(), new HtmlParser(), new PlainTextParser()));

    @Test
    void markdown_headingsBecomeNestedSections() throws IOException {
        String markdown = """
                # Runbook
                Intro text.

                ## Diagnosis
                Check the switch logs.

                ### Step 1
                - restart adapter
                - verify health

                ## Escalation
                Call the on-call SRE.
                """;

        ParsedDocument parsed = parse("text/markdown", markdown.getBytes(StandardCharsets.UTF_8));

        assertThat(parsed.parser()).isEqualTo("flexmark");
        assertThat(parsed.sections()).extracting(ParsedSection::headingPath).containsExactly(
                List.of("Runbook"),
                List.of("Runbook", "Diagnosis"),
                List.of("Runbook", "Diagnosis", "Step 1"),
                List.of("Runbook", "Escalation"));
        assertThat(parsed.sections().get(2).level()).isEqualTo(3);
        assertThat(parsed.sections().get(2).text()).contains("restart adapter", "verify health");
    }

    @Test
    void html_dropsScriptsAndKeepsHeadingsListsAndTables() throws IOException {
        String html = """
                <html><head><title>t</title><script>var secret = 1;</script></head><body>
                <nav>Home | Docs</nav>
                <h1>Guide</h1><p>Hello <b>world</b></p>
                <h2>Setup</h2><ul><li><p>step one</p></li><li>step two</li></ul>
                <table><tr><th>Field</th><th>Value</th></tr><tr><td>cutoff</td><td>23:00</td></tr></table>
                </body></html>
                """;

        ParsedDocument parsed = parse("text/html", html.getBytes(StandardCharsets.UTF_8));

        assertThat(parsed.sections()).extracting(ParsedSection::headingPath)
                .containsExactly(List.of("Guide"), List.of("Guide", "Setup"));
        assertThat(parsed.sections().get(0).text()).isEqualTo("Hello world");
        String setup = parsed.sections().get(1).text();
        assertThat(setup).contains("step one", "step two", "Field | Value", "cutoff | 23:00");
        assertThat(setup.indexOf("step one")).isEqualTo(setup.lastIndexOf("step one"));   // not duplicated
        assertThat(parsed.sections()).noneMatch(section -> section.text().contains("secret")
                || section.text().contains("Home | Docs"));
    }

    @Test
    void docx_wordHeadingStylesBecomeSections() throws IOException {
        ParsedDocument parsed = parse(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                TestDocuments.designDocx());

        assertThat(parsed.parser()).isEqualTo("poi-docx");
        assertThat(parsed.sections()).extracting(ParsedSection::headingPath)
                .containsExactly(List.of("Overview"), List.of("Overview", "Details"));
        assertThat(parsed.sections().get(1).text()).contains("Batches close every 15 minutes.", "cutoff | 23:00");
    }

    @Test
    void pdf_bookmarksBecomeSections_withPageNumbers() throws IOException {
        ParsedDocument parsed = parse("application/pdf", TestDocuments.runbookPdf("unit-test"));

        assertThat(parsed.parser()).isEqualTo("pdfbox");
        assertThat(parsed.pageCount()).isEqualTo(2);
        assertThat(parsed.sections()).extracting(ParsedSection::headingPath)
                .containsExactly(List.of("Introduction"), List.of("Resolution"));
        assertThat(parsed.sections()).extracting(ParsedSection::pageNo).containsExactly(1, 2);
        assertThat(parsed.sections().get(0).text()).contains("payments time out after 30 seconds");
        assertThat(parsed.sections().get(1).text()).contains("Restart the switch adapter");
    }

    @Test
    void plainText_isOneSection_withoutByteOrderMark() throws IOException {
        ParsedDocument parsed = parse("text/plain", "﻿line one\nline two".getBytes(StandardCharsets.UTF_8));

        assertThat(parsed.sections()).hasSize(1);
        assertThat(parsed.sections().getFirst().headingPath()).isEmpty();
        assertThat(parsed.sections().getFirst().text()).isEqualTo("line one\nline two");
    }

    @Test
    void brokenPdf_throwsIOException() {
        assertThatThrownBy(() -> parse("application/pdf", "this is not a pdf".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IOException.class);
    }

    @Test
    void unknownMimeType_isRejected() {
        assertThatThrownBy(() -> parse("image/png", new byte[]{1, 2, 3}))
                .isInstanceOf(UnparseableDocumentException.class);
    }

    private ParsedDocument parse(String mimeType, byte[] bytes) throws IOException {
        return parsers.parse(mimeType, new ByteArrayInputStream(bytes));
    }
}
