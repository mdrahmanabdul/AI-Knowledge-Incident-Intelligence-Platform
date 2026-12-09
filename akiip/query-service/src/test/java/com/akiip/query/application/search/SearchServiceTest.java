package com.akiip.query.application.search;

import com.akiip.commons.redaction.PiiRedactor;
import com.akiip.commons.security.CurrentUser;
import com.akiip.query.application.port.out.ChunkSearchPort;
import com.akiip.query.application.port.out.QueryEmbeddingPort;
import com.akiip.query.application.port.out.RerankPort;
import com.akiip.query.application.port.out.RerankUnavailableException;
import com.akiip.query.application.port.out.RetrievalLogPort;
import com.akiip.query.domain.search.ChunkHit;
import com.akiip.query.domain.search.SearchFilter;
import com.akiip.query.domain.search.SearchMode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The search flow with in-memory fakes for every port: fast, no Docker, no Spring. */
class SearchServiceTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final CurrentUser ALICE = new CurrentUser("sub-alice", "alice", null, TENANT, Set.of("sre"));

    private final ChunkHit a = hit("a");
    private final ChunkHit b = hit("b");
    private final ChunkHit c = hit("c");
    private final ChunkHit d = hit("d");
    private final ChunkHit e = hit("e");

    private final FakeChunks chunks = new FakeChunks(List.of(a, b, c, d), List.of(b, e, a));
    private final FakeEmbeddings embeddings = new FakeEmbeddings();
    private final FakeReranker reranker = new FakeReranker();
    private final FakeLog retrievalLog = new FakeLog();
    private final SearchService service = new SearchService(chunks, embeddings, reranker, retrievalLog,
            new PiiRedactor("unit-test-key-0123456789"), new SearchProperties(50, 60, 3, 100, 2000, 0.10));

    @Test
    void hybridSearch_fusesThenReranks_andReturnsTheTopResults() {
        // fused order: b (kw 2 + vec 1), a (kw 1 + vec 3), e, c, d.  Reranker prefers d, then c, then a.
        reranker.scores = text -> switch (text.substring(text.length() - 1)) {
            case "d" -> 0.95;
            case "c" -> 0.80;
            case "a" -> 0.40;
            default -> 0.01;
        };

        SearchOutcome outcome = service.search(ALICE, command("payment timeout", null));

        assertThat(outcome.reranked()).isTrue();
        assertThat(names(outcome)).containsExactly("d", "c", "a");          // final-results = 3
        assertThat(outcome.results().getFirst().hit().fusedRank()).isEqualTo(5);
        assertThat(outcome.results().getFirst().rerankScore()).isEqualTo(0.95);
        assertThat(outcome.topScore()).isEqualTo(0.95);
        assertThat(outcome.abstained()).isFalse();
        assertThat(outcome.keywordHits()).isEqualTo(4);
        assertThat(outcome.vectorHits()).isEqualTo(3);
        assertThat(reranker.textsSeen).hasSize(5);                            // all fused candidates
        assertThat(outcome.timingsMs()).containsKeys("keyword", "embed", "vector", "rerank");
        assertThat(retrievalLog.saved).containsExactly(outcome);
    }

    @Test
    void withoutRerank_returnsTheFusedOrder() {
        SearchOutcome outcome = service.search(ALICE, command("payment timeout", false));

        assertThat(names(outcome)).containsExactly("b", "a", "e", "c", "d");
        assertThat(outcome.reranked()).isFalse();
        assertThat(outcome.rerankFallback()).isNull();
        assertThat(reranker.textsSeen).isEmpty();
    }

    @Test
    void rerankerDown_fallsBackToFusedOrder_withTheReason() {
        reranker.failure = new RerankUnavailableException("Reranker unavailable: no answer within 8000 ms");

        SearchOutcome outcome = service.search(ALICE, command("payment timeout", null));

        assertThat(outcome.reranked()).isFalse();
        assertThat(outcome.rerankFallback()).contains("8000 ms");
        assertThat(names(outcome)).containsExactly("b", "a", "e");          // still only the final 3
        assertThat(outcome.abstained()).isFalse();
    }

    @Test
    void rerankerReturningTheWrongNumberOfScores_isTreatedAsUnavailable() {
        reranker.wrongCount = true;

        SearchOutcome outcome = service.search(ALICE, command("payment timeout", null));

        assertThat(outcome.reranked()).isFalse();
        assertThat(outcome.rerankFallback()).contains("scores");
    }

    @Test
    void lowRerankScores_abstain() {
        reranker.scores = text -> 0.03;

        SearchOutcome outcome = service.search(ALICE, command("best biryani in Hyderabad", null));

        assertThat(outcome.reranked()).isTrue();
        assertThat(outcome.abstained()).isTrue();
        assertThat(outcome.results()).hasSize(3);       // results are still returned, flagged as weak
    }

    @Test
    void nothingFound_abstains_withoutCallingTheReranker() {
        chunks.keyword = List.of();
        chunks.vector = List.of();

        SearchOutcome outcome = service.search(ALICE, command("anything", null));

        assertThat(outcome.results()).isEmpty();
        assertThat(outcome.abstained()).isTrue();
        assertThat(reranker.textsSeen).isEmpty();
    }

    @Test
    void embeddingModelDown_hybridContinuesWithKeywords_vectorModeFails() {
        embeddings.down = true;

        SearchOutcome hybrid = service.search(ALICE, command("payment timeout", false));

        assertThat(names(hybrid)).containsExactly("a", "b", "c", "d");
        assertThat(hybrid.vectorHits()).isZero();
        assertThat(hybrid.warnings()).singleElement().asString().contains("Vector search skipped");
        assertThatThrownBy(() -> service.search(ALICE,
                new SearchCommand("payment timeout", null, SearchMode.VECTOR, false, null)))
                .isInstanceOf(SearchUnavailableException.class);
    }

    @Test
    void personalData_isRedactedBeforeEveryStep() {
        reranker.scores = text -> 0.5;

        SearchOutcome outcome = service.search(ALICE, command("refund for rahul.k@okaxis card 4111 1111 1111 1111", null));

        assertThat(outcome.queryRedacted()).isTrue();
        assertThat(outcome.query()).contains("<VPA:", "<CARD:").doesNotContain("rahul.k", "4111 1111");
        assertThat(chunks.keywordQueries).singleElement().isEqualTo(outcome.query());
        assertThat(embeddings.queries).singleElement().isEqualTo(outcome.query());
        assertThat(reranker.queriesSeen).singleElement().isEqualTo(outcome.query());
        assertThat(retrievalLog.saved.getFirst().query()).isEqualTo(outcome.query());
    }

    @Test
    void failingLogWrite_doesNotFailTheSearch() {
        retrievalLog.down = true;

        assertThat(service.search(ALICE, command("payment timeout", false)).results()).hasSize(5);
    }

    @Test
    void modesAndFilters_arePassedToTheSearchPort() {
        service.search(ALICE, new SearchCommand("x", Set.of("runbook", " Postmortem "), SearchMode.KEYWORD, false, 2));

        assertThat(chunks.lastFilter.tenantId()).isEqualTo(TENANT);
        assertThat(chunks.lastFilter.docTypes()).containsExactlyInAnyOrder("RUNBOOK", "POSTMORTEM");
        assertThat(embeddings.queries).isEmpty();                            // KEYWORD: no vector search
    }

    @Test
    void invalidRequests_areRejected() {
        assertThatThrownBy(() -> service.search(ALICE, command(" ", null)))
                .isInstanceOf(InvalidSearchRequestException.class);
        assertThatThrownBy(() -> service.search(ALICE, command("x".repeat(2001), null)))
                .isInstanceOf(InvalidSearchRequestException.class).hasMessageContaining("2000");
        assertThatThrownBy(() -> service.search(ALICE, new SearchCommand("x", Set.of("NOVEL"), null, null, null)))
                .isInstanceOf(InvalidSearchRequestException.class).hasMessageContaining("NOVEL");
        assertThatThrownBy(() -> service.search(ALICE, new SearchCommand("x", null, null, null, 0)))
                .isInstanceOf(InvalidSearchRequestException.class);
        assertThatThrownBy(() -> service.search(ALICE, new SearchCommand("x", null, null, null, 51)))
                .isInstanceOf(InvalidSearchRequestException.class);
    }

    // ---------------------------------------------------------------- fakes

    private static SearchCommand command(String query, Boolean rerank) {
        return new SearchCommand(query, null, null, rerank, null);
    }

    private static List<String> names(SearchOutcome outcome) {
        return outcome.results().stream().map(r -> r.hit().chunk().title()).toList();
    }

    private static ChunkHit hit(String name) {
        return new ChunkHit(UUID.nameUUIDFromBytes(name.getBytes()), UUID.randomUUID(), null, name, "RUNBOOK",
                "Section", "Text " + name, 0.5);
    }

    private static final class FakeChunks implements ChunkSearchPort {
        List<ChunkHit> keyword;
        List<ChunkHit> vector;
        SearchFilter lastFilter;
        final List<String> keywordQueries = new ArrayList<>();

        FakeChunks(List<ChunkHit> keyword, List<ChunkHit> vector) {
            this.keyword = keyword;
            this.vector = vector;
        }

        @Override
        public List<ChunkHit> keywordSearch(SearchFilter filter, String query, int limit) {
            lastFilter = filter;
            keywordQueries.add(query);
            return keyword.stream().limit(limit).toList();
        }

        @Override
        public List<ChunkHit> vectorSearch(SearchFilter filter, float[] queryVector, int limit) {
            lastFilter = filter;
            return vector.stream().limit(limit).toList();
        }
    }

    private static final class FakeEmbeddings implements QueryEmbeddingPort {
        boolean down;
        final List<String> queries = new ArrayList<>();

        @Override
        public float[] embedQuery(String query) {
            if (down) {
                throw new IllegalStateException("Connection refused");
            }
            queries.add(query);
            return new float[DIMENSIONS];
        }
    }

    private static final class FakeReranker implements RerankPort {
        Function<String, Double> scores = text -> 0.5;
        RuntimeException failure;
        boolean wrongCount;
        final List<String> textsSeen = new ArrayList<>();
        final List<String> queriesSeen = new ArrayList<>();

        @Override
        public boolean enabled() {
            return true;
        }

        @Override
        public List<Double> score(String query, List<String> texts) {
            if (failure != null) {
                throw failure;
            }
            queriesSeen.add(query);
            textsSeen.addAll(texts);
            List<Double> result = new ArrayList<>(texts.stream().map(scores).toList());
            if (wrongCount) {
                result.removeLast();
            }
            return result;
        }
    }

    private static final class FakeLog implements RetrievalLogPort {
        boolean down;
        final List<SearchOutcome> saved = new ArrayList<>();

        @Override
        public void save(String userSubject, SearchFilter filter, SearchOutcome outcome) {
            if (down) {
                throw new IllegalStateException("database down");
            }
            saved.add(outcome);
        }
    }
}
