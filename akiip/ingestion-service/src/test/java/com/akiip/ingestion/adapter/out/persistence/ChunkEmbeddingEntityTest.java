package com.akiip.ingestion.adapter.out.persistence;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The pgvector text format both ways ("[0.1,0.2]"), including tiny numbers in scientific notation. */
class ChunkEmbeddingEntityTest {

    @Test
    void vectorLiteral_roundTrips() {
        float[] vector = {1.0E-4f, -2.5E-5f, 3.0f, 0.12345679f};

        String literal = ChunkEmbeddingEntity.toVectorLiteral(vector);

        assertThat(literal).isEqualTo("[1.0E-4,-2.5E-5,3.0,0.12345679]");
        assertThat(ChunkEmbeddingEntity.fromVectorLiteral(literal)).containsExactly(vector);
    }

    @Test
    void postgresTextOutput_isParsed() {
        // what Postgres returns for embedding::text
        assertThat(ChunkEmbeddingEntity.fromVectorLiteral("[0.0001,-2.5e-05,3]"))
                .containsExactly(1.0E-4f, -2.5E-5f, 3.0f);
    }
}
