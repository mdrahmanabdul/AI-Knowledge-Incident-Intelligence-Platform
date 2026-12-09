package com.akiip.query.application.answer;

import com.akiip.query.application.search.SearchResultItem;
import com.akiip.query.domain.answer.SourceChunk;
import com.akiip.query.domain.search.ChunkHit;
import com.akiip.query.domain.search.FusedHit;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ContextAssemblerTest {

    private final UUID document = UUID.randomUUID();
    private final Map<UUID, SourceChunk> chunks = new HashMap<>();

    private UUID parent(String content) {
        UUID id = UUID.randomUUID();
        chunks.put(id, new SourceChunk(id, document, null, "PARENT", "Runbook", "RUNBOOK", 3, "Runbook > Fix", content,
                null, true, "ACTIVE", null, null));
        return id;
    }

    private SearchResultItem child(int rank, UUID parentId, String content) {
        UUID id = UUID.randomUUID();
        chunks.put(id, new SourceChunk(id, document, parentId, "CHILD", "Runbook", "RUNBOOK", 3, "Runbook > Fix > Step",
                content, 4, true, "ACTIVE", null, null));
        ChunkHit hit = new ChunkHit(id, document, parentId, "Runbook", "RUNBOOK", "Runbook > Fix > Step", content, 0.5);
        return new SearchResultItem(rank, new FusedHit(hit, rank, 0.1, rank, 0.8, 0.03, rank), 0.9 - rank / 10.0);
    }

    @Test
    void childrenOfTheSameParent_becomeOneSource_withTheParentText() {
        UUID p = parent("Step 1. Restart the adapter. Step 2. Check bank health.");
        List<NumberedSource> sources = ContextAssembler.assemble(
                List.of(child(1, p, "Restart the adapter."), child(2, p, "Check bank health.")), chunks, 8, 3000, 1000);

        assertThat(sources).hasSize(1);
        NumberedSource source = sources.getFirst();
        assertThat(source.n()).isEqualTo(1);
        assertThat(source.contextChunkId()).isEqualTo(p);
        assertThat(source.text()).isEqualTo("Runbook > Fix\nStep 1. Restart the adapter. Step 2. Check bank health.");
        assertThat(source.snippet()).isEqualTo("Restart the adapter.");
        assertThat(source.versionNo()).isEqualTo(3);
        assertThat(source.pageNo()).isEqualTo(4);
    }

    @Test
    void parentLongerThanMaxSourceTokens_isReplacedByTheChild() {
        UUID p = parent("x".repeat(4_400));   // ~1100 tokens
        List<NumberedSource> sources = ContextAssembler.assemble(List.of(child(1, p, "Restart the adapter.")), chunks,
                8, 3000, 1000);

        assertThat(sources.getFirst().contextChunkId()).isEqualTo(sources.getFirst().chunkId());
        assertThat(sources.getFirst().text()).endsWith("Restart the adapter.");
    }

    @Test
    void tokenBudget_skipsSourcesThatDoNotFit_butAlwaysKeepsTheBest() {
        SearchResultItem big = child(1, null, "a".repeat(2_000));     // 500 tokens, more than the budget
        SearchResultItem other = child(2, null, "b".repeat(400));     // 100 tokens
        List<NumberedSource> sources = ContextAssembler.assemble(List.of(big, other), chunks, 8, 300, 300);

        assertThat(sources).hasSize(1);
        assertThat(sources.getFirst().tokens()).isLessThanOrEqualTo(300);
        assertThat(sources.getFirst().text()).endsWith("…");
    }

    @Test
    void numbersFollowTheRankOrder_andMaxSourcesIsRespected() {
        List<NumberedSource> sources = ContextAssembler.assemble(
                List.of(child(1, null, "one"), child(2, null, "two"), child(3, null, "three")), chunks, 2, 3000, 1000);

        assertThat(sources).extracting(NumberedSource::n).containsExactly(1, 2);
        assertThat(sources).extracting(NumberedSource::snippet).containsExactly("one", "two");
    }
}
