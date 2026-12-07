package com.akiip.ingestion.application.chunking;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class RecursiveTextSplitterTest {

    private final RecursiveTextSplitter splitter = new RecursiveTextSplitter();

    @Test
    void shortText_staysOneChunk() {
        assertThat(splitter.split("Restart the switch adapter.", 200, 400))
                .containsExactly("Restart the switch adapter.");
    }

    @Test
    void longText_isSplitIntoChunksOf200To400Tokens_atParagraphOrSentenceBoundaries() {
        String text = IntStream.range(0, 60)
                .mapToObj(i -> "Paragraph " + i + ". The settlement batch for RuPay closes at the cutoff and "
                        + "the reconciliation job compares acquirer and issuer totals before posting.")
                .collect(Collectors.joining("\n\n"));

        List<String> chunks = splitter.split(text, 200, 400);

        assertThat(chunks).hasSizeGreaterThan(3);
        assertThat(chunks).allSatisfy(chunk -> assertThat(TokenCounter.count(chunk)).isLessThanOrEqualTo(400));
        assertThat(chunks).allSatisfy(chunk -> assertThat(TokenCounter.count(chunk)).isGreaterThanOrEqualTo(200));
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk).startsWith("Paragraph"));   // cut between paragraphs
        assertThat(String.join(" ", chunks).replaceAll("\\s+", " "))
                .isEqualTo(text.replaceAll("\\s+", " "));                                       // nothing lost
    }

    @Test
    void oneHugeParagraph_fallsBackToSentences() {
        String text = IntStream.range(0, 80)
                .mapToObj(i -> "Sentence number " + i + " explains one step of the incident runbook")
                .collect(Collectors.joining(". ")) + ".";

        List<String> chunks = splitter.split(text, 200, 400);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk -> assertThat(TokenCounter.count(chunk)).isLessThanOrEqualTo(400));
        assertThat(chunks.subList(0, chunks.size() - 1)).allSatisfy(chunk -> assertThat(chunk).endsWith("."));
    }

    @Test
    void textWithoutAnySeparator_isHardCut() {
        String blob = "A".repeat(5000);   // e.g. a base64 attachment

        List<String> chunks = splitter.split(blob, 200, 400);

        assertThat(chunks).allSatisfy(chunk -> assertThat(TokenCounter.count(chunk)).isLessThanOrEqualTo(400));
        assertThat(String.join("", chunks)).isEqualTo(blob);
    }

    @Test
    void smallTail_isRebalancedWithThePreviousChunk() {
        String text = IntStream.range(0, 21)
                .mapToObj(i -> "Line " + i + " of the escalation matrix lists the owner team and phone.")
                .collect(Collectors.joining("\n"));

        List<String> chunks = splitter.split(text, 60, 120);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(TokenCounter.count(chunks.getLast())).isGreaterThanOrEqualTo(60);
    }

    @Test
    void tokenCounter_wordsCostLengthDividedBy4_punctuationOne() {
        assertThat(TokenCounter.count("")).isZero();
        assertThat(TokenCounter.count("the")).isEqualTo(1);
        assertThat(TokenCounter.count("restart")).isEqualTo(2);
        assertThat(TokenCounter.count("restart now!")).isEqualTo(4);
    }
}
