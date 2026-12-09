package com.akiip.query.domain.search;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class ReciprocalRankFusionTest {

    private static final int K = 60;

    private final ChunkHit a = hit("a", 0.9);
    private final ChunkHit b = hit("b", 0.8);
    private final ChunkHit c = hit("c", 0.7);
    private final ChunkHit d = hit("d", 0.6);

    @Test
    void chunkFoundByBothMethods_beatsChunkRankedFirstByOnlyOne() {
        // keyword: a, b, c     vector: d, c, b
        List<FusedHit> fused = ReciprocalRankFusion.fuse(List.of(a, b, c), List.of(d, c, b), K, 10);

        // b: 1/62 + 1/63 = 0.03200   c: 1/63 + 1/62 = 0.03200   a: 1/61 = 0.01639   d: 1/61 = 0.01639
        assertThat(fused).extracting(hit -> hit.chunk().chunkId()).containsExactly(id("b"), id("c"), id("a"), id("d"));
        assertThat(fused.getFirst().rrfScore()).isCloseTo(1.0 / 62 + 1.0 / 63, within(1e-12));
        assertThat(fused).extracting(FusedHit::fusedRank).containsExactly(1, 2, 3, 4);
    }

    @Test
    void keepsTheRankOfEachMethod_nullWhenNotFound() {
        List<FusedHit> fused = ReciprocalRankFusion.fuse(List.of(a, b), List.of(b, c), K, 10);

        FusedHit fusedB = fused.stream().filter(h -> h.chunk().chunkId().equals(id("b"))).findFirst().orElseThrow();
        FusedHit fusedA = fused.stream().filter(h -> h.chunk().chunkId().equals(id("a"))).findFirst().orElseThrow();
        FusedHit fusedC = fused.stream().filter(h -> h.chunk().chunkId().equals(id("c"))).findFirst().orElseThrow();

        assertThat(fusedB.keywordRank()).isEqualTo(2);
        assertThat(fusedB.vectorRank()).isEqualTo(1);
        assertThat(fusedB.keywordScore()).isEqualTo(0.8);
        assertThat(fusedA.vectorRank()).isNull();
        assertThat(fusedA.vectorSimilarity()).isNull();
        assertThat(fusedC.keywordRank()).isNull();
    }

    @Test
    void equalScores_areOrderedByBestSingleRank_thenId() {
        // a: keyword 1 (1/61). d: vector 1 (1/61). Same score, same best rank -> by id: a before d
        // b: keyword 2 only, c: vector 2 only -> 1/62 each -> b before c
        List<FusedHit> fused = ReciprocalRankFusion.fuse(List.of(a, b), List.of(d, c), K, 10);

        assertThat(fused).extracting(hit -> hit.chunk().chunkId()).containsExactly(id("a"), id("d"), id("b"), id("c"));
    }

    @Test
    void oneEmptyList_keepsTheOtherListsOrder() {
        List<FusedHit> fused = ReciprocalRankFusion.fuse(List.of(), List.of(c, a, b), K, 10);

        assertThat(fused).extracting(hit -> hit.chunk().chunkId()).containsExactly(id("c"), id("a"), id("b"));
        assertThat(fused).allSatisfy(hit -> assertThat(hit.keywordRank()).isNull());
    }

    @Test
    void limit_cutsTheFusedList() {
        assertThat(ReciprocalRankFusion.fuse(List.of(a, b, c), List.of(d), K, 2)).hasSize(2);
        assertThat(ReciprocalRankFusion.fuse(List.of(), List.of(), K, 10)).isEmpty();
    }

    @Test
    void duplicateInOneList_countsOnce_withItsBestRank() {
        List<FusedHit> fused = ReciprocalRankFusion.fuse(List.of(a, b, a), List.of(), K, 10);

        assertThat(fused).hasSize(2);
        assertThat(fused.getFirst().keywordRank()).isEqualTo(1);
        assertThat(fused.getFirst().rrfScore()).isCloseTo(1.0 / 61, within(1e-12));
    }

    @Test
    void smallerK_rewardsTopRanksMore() {
        // a: keyword rank 1 only. b: keyword rank 4 and vector rank 4.
        List<FusedHit> sharp = ReciprocalRankFusion.fuse(List.of(a, c, d, b), List.of(c, d, hit("x", 0), b), 1, 10);
        List<FusedHit> flat = ReciprocalRankFusion.fuse(List.of(a, c, d, b), List.of(c, d, hit("x", 0), b), 1000, 10);

        // a: 1/(k+1) only. b: 2/(k+4). k=1: a 0.5 > b 0.4. k=1000: a 0.000999 < b 0.001992
        assertThat(position(sharp, "a")).isLessThan(position(sharp, "b"));
        assertThat(position(flat, "a")).isGreaterThan(position(flat, "b"));
    }

    @Test
    void kMustBePositive() {
        assertThatThrownBy(() -> ReciprocalRankFusion.fuse(List.of(a), List.of(), 0, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static int position(List<FusedHit> fused, String name) {
        for (FusedHit hit : fused) {
            if (hit.chunk().chunkId().equals(id(name))) {
                return hit.fusedRank();
            }
        }
        throw new AssertionError(name + " not in result");
    }

    private static ChunkHit hit(String name, double score) {
        return new ChunkHit(id(name), UUID.randomUUID(), null, "Doc " + name, "RUNBOOK", "Section " + name,
                "Text " + name, score);
    }

    /** Stable ids whose order matches the names: a < b < c < d < x. */
    private static UUID id(String name) {
        return UUID.fromString("00000000-0000-0000-0000-0000000000" + String.format("%02x", (int) name.charAt(0)));
    }
}
