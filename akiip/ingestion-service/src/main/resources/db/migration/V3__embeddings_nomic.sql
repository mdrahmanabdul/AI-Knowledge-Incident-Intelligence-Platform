-- =====================================================================
-- AKIIP schema v3 (Day 8): embeddings with nomic-embed-text (768 dimensions)
-- =====================================================================

-- V1 sized the vector for BGE-M3 (1024). We use nomic-embed-text from local Ollama,
-- which produces 768 numbers per text. A vector column has a fixed size, so:
-- 1. remove any 1024-dim rows (only test data existed before Day 8; real ones are rebuilt by re-indexing)
-- 2. change the column, 3. rebuild the HNSW similarity index.
DELETE FROM chunk_embedding;
DROP INDEX IF EXISTS idx_chunk_embedding_hnsw;
ALTER TABLE chunk_embedding ALTER COLUMN embedding TYPE vector(768);
CREATE INDEX idx_chunk_embedding_hnsw ON chunk_embedding USING hnsw (embedding vector_cosine_ops);

-- ---------------------------------------------------------------------
-- embedding_cache: "we already embedded exactly this text with this model".
-- Key = SHA-256 of the text sent to the model + model name. When a new document
-- version is uploaded, unchanged chunks hit the cache and are not sent to the model
-- again. A vector reveals nothing beyond the text itself, so the cache is shared
-- across tenants; it is never searched directly.
-- ---------------------------------------------------------------------
CREATE TABLE embedding_cache (
    content_hash  VARCHAR(64)  NOT NULL,
    model         TEXT         NOT NULL,
    embedding     vector(768)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (content_hash, model)
);
