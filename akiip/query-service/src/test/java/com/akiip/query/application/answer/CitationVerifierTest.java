package com.akiip.query.application.answer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.akiip.query.application.answer.SourcesForTests.source;
import static org.assertj.core.api.Assertions.assertThat;

class CitationVerifierTest {

    private final List<NumberedSource> sources = List.of(
            source(1, "UPI Switch Timeout Runbook", "Customers see payment pending. The gateway returns HTTP 504 and logs "
                    + "ERR-1042. Restart the upi-switch-adapter pods one at a time."),
            source(2, "Kafka Consumer Lag Runbook", "When the consumer group ledger-writer falls behind, look for "
                    + "rebalance storms and slow database writes."));

    @Test
    void sentencesThatRepeatTheirSource_areSupported() {
        CitationVerifier.Result result = CitationVerifier.verify(
                "The gateway returns HTTP 504 and logs ERR-1042 [1]. Restart the upi-switch-adapter pods one at a time [1].",
                sources, 0.45);

        assertThat(result.groundedness()).isEqualTo(1.0);
        assertThat(result.verified()).containsExactly(1);
        assertThat(result.unsupportedSentences()).isEmpty();
    }

    @Test
    void wrongSourceCited_isNotSupported() {
        CitationVerifier.Result result = CitationVerifier.verify(
                "Restart the upi-switch-adapter pods one at a time [2].", sources, 0.45);

        assertThat(result.groundedness()).isEqualTo(0.0);
        assertThat(result.verified()).isEmpty();
        assertThat(result.bestSupport().get(2)).isLessThan(0.45);
    }

    @Test
    void anErrorCodeTheSourceDoesNotContain_failsTheCheck() {
        CitationVerifier.Result result = CitationVerifier.verify(
                "The gateway returns HTTP 504 and logs ERR-2077 [1].", sources, 0.45);

        assertThat(result.verified()).isEmpty();
    }

    @Test
    void claimsWithoutCitations_lowerGroundedness_connectorsDoNotCount() {
        CitationVerifier.Result result = CitationVerifier.verify("""
                Do the following:
                1. Restart the upi-switch-adapter pods one at a time [1].
                2. Increase the database connection pool size to two hundred connections.""", sources, 0.45);

        assertThat(result.claims()).isEqualTo(2);
        assertThat(result.groundedness()).isEqualTo(0.5);
        assertThat(result.unsupportedSentences()).hasSize(1).first().asString().contains("connection pool");
    }

    @Test
    void citationAfterTheFullStop_belongsToTheSentenceBefore() {
        assertThat(CitationVerifier.sentences("Look for rebalance storms. [2] Then check writes."))
                .containsExactly("Look for rebalance storms [2].", "Then check writes.");
    }

    @Test
    void lightStemming() {
        assertThat(CitationVerifier.stem("restarting")).isEqualTo("restart");
        assertThat(CitationVerifier.stem("retries")).isEqualTo("retry");
        assertThat(CitationVerifier.stem("ERR-1042".toLowerCase())).isEqualTo("err-1042");
    }
}
