package com.akiip.ingestion.application.contextual;

import com.akiip.ingestion.adapter.out.persistence.ChunkEntity;
import com.akiip.ingestion.adapter.out.persistence.ChunkRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentRepository;
import com.akiip.ingestion.application.port.out.ContextGeneratorPort;
import com.akiip.ingestion.domain.ChunkLevel;
import com.akiip.ingestion.domain.Classification;
import com.akiip.ingestion.domain.DocType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Day 27: contextual retrieval adds a situating sentence, reuses earlier ones, and never fails ingestion. */
class ChunkContextualizerTest {

    private final UUID tenant = UUID.randomUUID();
    private final UUID document = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final ChunkRepository chunks = mock(ChunkRepository.class);
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final List<String> prompts = new ArrayList<>();
    private volatile boolean llmDown;

    private final ContextGeneratorPort llm = (title, doc, chunk) -> {
        if (llmDown) {
            throw new IllegalStateException("Connection refused");
        }
        prompts.add(title + "|" + chunk);
        return "  Mitigation step of the " + title + ".  ";
    };

    private ChunkContextualizer contextualizer(boolean enabled) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("llm", llm);
        TransactionTemplate transaction = new TransactionTemplate(new AbstractPlatformTransactionManager() {
            protected Object doGetTransaction() { return new Object(); }
            protected void doBegin(Object t, org.springframework.transaction.TransactionDefinition d) { }
            protected void doCommit(DefaultTransactionStatus s) { }
            protected void doRollback(DefaultTransactionStatus s) { }
        });
        return new ChunkContextualizer(beans.getBeanProvider(ContextGeneratorPort.class), chunks, documents, transaction,
                enabled, 200);
    }

    private ChunkEntity chunk(int ordinal, ChunkLevel level, String content) {
        return new ChunkEntity(tenant, document, version, 1, level, ordinal, "Runbook > Fix", content, 10, "hash-" + content);
    }

    @Test
    void childChunksGetASituatingSentence_summariesDoNot() {
        when(documents.findById(document)).thenReturn(Optional.of(new DocumentEntity(tenant, UUID.randomUUID(), "x.md",
                "UPI Switch Timeout Runbook", DocType.RUNBOOK, "text/markdown", Classification.INTERNAL)));
        when(chunks.findFirstByDocumentIdAndContentHashAndContextPrefixIsNotNull(any(), any())).thenReturn(Optional.empty());
        ChunkEntity child = chunk(0, ChunkLevel.CHILD, "Restart one pod at a time.");
        ChunkEntity summary = chunk(1, ChunkLevel.SUMMARY, "Operations: GET /x");

        int added = contextualizer(true).addContext(List.of(child, summary));

        assertThat(added).isEqualTo(1);
        assertThat(child.getContextPrefix()).isEqualTo("Mitigation step of the UPI Switch Timeout Runbook.");
        assertThat(summary.getContextPrefix()).isNull();
        assertThat(prompts).containsExactly("UPI Switch Timeout Runbook|Restart one pod at a time.");
    }

    @Test
    void sameTextInAnEarlierVersion_reusesItsSentence_withoutAnLlmCall() {
        when(documents.findById(document)).thenReturn(Optional.empty());
        ChunkEntity earlier = chunk(0, ChunkLevel.CHILD, "Restart one pod at a time.");
        earlier.setContextPrefix("Known context.");
        when(chunks.findFirstByDocumentIdAndContentHashAndContextPrefixIsNotNull(any(), any())).thenReturn(Optional.of(earlier));
        ChunkEntity child = chunk(0, ChunkLevel.CHILD, "Restart one pod at a time.");

        contextualizer(true).addContext(List.of(child));

        assertThat(child.getContextPrefix()).isEqualTo("Known context.");
        assertThat(prompts).isEmpty();
    }

    @Test
    void modelDown_chunkIsEmbeddedWithoutContext() {
        when(documents.findById(document)).thenReturn(Optional.empty());
        when(chunks.findFirstByDocumentIdAndContentHashAndContextPrefixIsNotNull(any(), any())).thenReturn(Optional.empty());
        llmDown = true;
        ChunkEntity child = chunk(0, ChunkLevel.CHILD, "Restart one pod at a time.");

        assertThat(contextualizer(true).addContext(List.of(child))).isZero();
        assertThat(child.getContextPrefix()).isNull();
    }

    @Test
    void disabled_doesNothing() {
        assertThat(contextualizer(false).enabled()).isFalse();
        assertThat(contextualizer(false).addContext(List.of(chunk(0, ChunkLevel.CHILD, "x")))).isZero();
    }
}
