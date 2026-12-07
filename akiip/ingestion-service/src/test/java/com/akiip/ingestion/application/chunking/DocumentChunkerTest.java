package com.akiip.ingestion.application.chunking;

import com.akiip.ingestion.application.parsing.ParsedDocumentFile;
import com.akiip.ingestion.application.parsing.ParsedSection;
import com.akiip.ingestion.domain.ChunkLevel;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Plain unit tests (no Spring, no Docker): heading-aware parent/child chunks and OpenAPI operations. */
class DocumentChunkerTest {

    private final DocumentChunker chunker = new DocumentChunker(JsonMapper.builder().build(), 200, 400, 400, 1200);

    @Test
    void sections_becomeParentsWithChildren_andChunksNeverCrossHeadings() {
        String longText = IntStream.range(0, 40)
                .mapToObj(i -> "Step " + i + ": check the switch adapter logs for ERR-1042 and compare the "
                        + "acquirer timeout with the issuer timeout before restarting anything.")
                .collect(Collectors.joining("\n\n"));
        ParsedDocumentFile document = document("text/markdown",
                new ParsedSection(0, List.of("Runbook"), 1, null, "Short intro."),
                new ParsedSection(1, List.of("Runbook", "Diagnosis"), 2, null, longText));

        List<ChunkDraft> chunks = chunker.chunk(document);

        List<ChunkDraft> parents = chunks.stream().filter(c -> c.level() == ChunkLevel.PARENT).toList();
        List<ChunkDraft> children = chunks.stream().filter(c -> c.level() == ChunkLevel.CHILD).toList();

        // section 1 -> 1 parent; long section 2 -> several parents of at most 1200 tokens
        assertThat(parents.getFirst().sectionPath()).isEqualTo("Runbook");
        assertThat(parents.getFirst().content()).isEqualTo("Short intro.");
        assertThat(parents.size()).isGreaterThan(2);
        assertThat(parents).allSatisfy(p -> assertThat(p.tokenCount()).isLessThanOrEqualTo(1200));

        // every child points at a parent of the same section and is at most 400 tokens
        assertThat(children).allSatisfy(child -> {
            ChunkDraft parent = parents.get(child.parentOrdinal());
            assertThat(child.headingPath()).isEqualTo(parent.headingPath());
            assertThat(parent.content()).contains(child.content());
            assertThat(child.tokenCount()).isLessThanOrEqualTo(400);
        });

        // ordinals count per level: 0, 1, 2, ...
        assertThat(parents).extracting(ChunkDraft::ordinal)
                .containsExactlyElementsOf(IntStream.range(0, parents.size()).boxed().toList());
        assertThat(children).extracting(ChunkDraft::ordinal)
                .containsExactlyElementsOf(IntStream.range(0, children.size()).boxed().toList());

        // metadata is extracted per chunk
        assertThat(children.getLast().metadata()).containsEntry("errorCodes", List.of("ERR-1042"));
    }

    @Test
    void sameInput_givesSameChunks() {
        ParsedDocumentFile document = document("text/plain",
                new ParsedSection(0, List.of(), 0, 3, "Restart the switch adapter. " + "word ".repeat(900)));

        assertThat(chunker.chunk(document)).isEqualTo(chunker.chunk(document));
        assertThat(chunker.chunk(document).getFirst().pageNo()).isEqualTo(3);
    }

    @Test
    void openApiYaml_isChunkedOnePerOperation_plusASummary() {
        String spec = """
                openapi: 3.0.3
                info:
                  title: Payments API
                  version: "1.4"
                  description: Create and refund payments.
                paths:
                  /payments:
                    post:
                      operationId: createPayment
                      tags: [payments]
                      summary: Create a payment
                      requestBody:
                        content:
                          application/json:
                            schema:
                              $ref: '#/components/schemas/PaymentRequest'
                      responses:
                        201:
                          description: Created
                        422:
                          description: Validation failed, error code PAY_4221
                  /payments/{id}/refund:
                    parameters:
                      - name: id
                        in: path
                        required: true
                        schema:
                          type: string
                    post:
                      operationId: refundPayment
                      tags: [refunds]
                      summary: Refund a payment
                      responses:
                        '202':
                          description: Refund accepted
                        '404':
                          description: Payment not found
                    get:
                      operationId: getRefund
                      responses:
                        '200':
                          description: The refund
                """;

        List<ChunkDraft> chunks = chunker.chunk(document("application/yaml",
                new ParsedSection(0, List.of(), 0, null, spec)));

        assertThat(chunks).extracting(ChunkDraft::level)
                .containsExactly(ChunkLevel.SUMMARY, ChunkLevel.CHILD, ChunkLevel.CHILD, ChunkLevel.CHILD);
        assertThat(chunks.getFirst().content()).contains("Payments API (version 1.4)",
                "- POST /payments: Create a payment", "- POST /payments/{id}/refund: Refund a payment");

        ChunkDraft create = chunks.get(1);
        assertThat(create.sectionPath()).isEqualTo("Payments API > payments > POST /payments");
        assertThat(create.metadata()).containsEntry("httpMethod", "POST").containsEntry("path", "/payments")
                .containsEntry("operationId", "createPayment").containsEntry("httpStatuses", List.of("201", "422"))
                .containsEntry("errorCodes", List.of("PAY_4221"));
        assertThat(create.content()).contains("Request body: application/json -> PaymentRequest");

        ChunkDraft refund = chunks.get(2);
        assertThat(refund.content()).contains("POST /payments/{id}/refund", "- id (path, required, string)",
                "- 404: Payment not found");
        assertThat(chunks.get(3).metadata()).containsEntry("httpMethod", "GET");
        assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.parentOrdinal()).isNull());
    }

    @Test
    void yamlThatIsNotOpenApi_isChunkedAsText() {
        List<ChunkDraft> chunks = chunker.chunk(document("application/yaml",
                new ParsedSection(0, List.of(), 0, null, "groups:\n  - name: upi\n    rules:\n      - alert: UpiSwitchTimeoutHigh\n")));

        assertThat(chunks).extracting(ChunkDraft::level).containsExactly(ChunkLevel.PARENT, ChunkLevel.CHILD);
        assertThat(chunks.get(1).metadata()).containsEntry("alertNames", List.of("UpiSwitchTimeoutHigh"));
    }

    private static ParsedDocumentFile document(String mimeType, ParsedSection... sections) {
        return new ParsedDocumentFile(1, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Test doc",
                "test", mimeType, "test", null, Instant.now(), List.of(sections), Map.of());
    }
}
