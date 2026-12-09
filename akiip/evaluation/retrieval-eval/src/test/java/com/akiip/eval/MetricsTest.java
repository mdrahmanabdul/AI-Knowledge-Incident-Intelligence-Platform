package com.akiip.eval;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class MetricsTest {

    private final List<String> ranking = Metrics.distinctDocuments(List.of("a", "a", "b", "c", "d", "c"));

    @Test
    void severalChunksOfOneDocumentCountOnce() {
        assertThat(ranking).containsExactly("a", "b", "c", "d");
    }

    @Test
    void hitRecallAndReciprocalRank() {
        assertThat(Metrics.hitAt(ranking, List.of("c"), 1)).isZero();
        assertThat(Metrics.hitAt(ranking, List.of("c"), 3)).isEqualTo(1.0);
        assertThat(Metrics.recallAt(ranking, List.of("b", "x"), 10)).isEqualTo(0.5);
        assertThat(Metrics.reciprocalRank(ranking, List.of("c", "d"))).isEqualTo(1.0 / 3);
        assertThat(Metrics.reciprocalRank(ranking, List.of("x"))).isZero();
    }

    @Test
    void ndcgIsOneForAPerfectOrder_andLowerForALateHit() {
        assertThat(Metrics.ndcgAt(ranking, List.of("a"), 10)).isEqualTo(1.0);
        assertThat(Metrics.ndcgAt(ranking, List.of("b"), 10)).isCloseTo(1 / (Math.log(3) / Math.log(2)), within(1e-9));
        assertThat(Metrics.ndcgAt(ranking, List.of("x"), 10)).isZero();
    }

    @Test
    void factRecallAndCitationPrecision() {
        assertThat(Metrics.factRecall("Raise max.poll.records to 100 [1].", List.of("MAX.POLL.RECORDS", "12"))).isEqualTo(0.5);
        assertThat(Metrics.citationPrecision(List.of("a", "x"), List.of("a"))).isEqualTo(0.5);
        assertThat(Metrics.citationPrecision(List.of(), List.of("a"))).isNull();
    }

    @Test
    void percentile() {
        assertThat(Metrics.percentile(List.of(5L, 1L, 3L, 2L, 4L), 50)).isEqualTo(3);
        assertThat(Metrics.percentile(List.of(5L, 1L, 3L, 2L, 4L), 95)).isEqualTo(5);
    }

    @Test
    void options() {
        assertThat(EvaluationRunner.options(new String[]{"--answers", "--min-recall", "0.7"}))
                .containsEntry("answers", "true").containsEntry("min-recall", "0.7");
    }
}
