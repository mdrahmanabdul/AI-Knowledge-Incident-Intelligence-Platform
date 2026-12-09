-- =====================================================================
-- AKIIP schema v5 (Days 11-12): retrieval_log
-- =====================================================================
-- One row per search (POST /api/v1/search in query-service, later also every RAG question).
-- It answers "why did the user get these results?": which chunks each method found, at which
-- rank, what the reranker scored, how long each step took. The golden-set evaluation (Day 18)
-- and the knowledge-gap report (Day 26, clusters of abstained questions) read it.
--
-- Migrations for the whole database live in ingestion-service; query-service only reads and
-- writes rows (its tests apply these same files).
--
-- Privacy: query_text is stored AFTER PII redaction (Day 9 PiiRedactor), never as typed.
-- ---------------------------------------------------------------------
CREATE TABLE retrieval_log (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    user_subject     TEXT         NOT NULL,                  -- JWT "sub" of the caller
    query_text       TEXT         NOT NULL,                  -- redacted question
    mode             TEXT         NOT NULL,                  -- HYBRID / KEYWORD / VECTOR
    filters          JSONB        NOT NULL DEFAULT '{}'::jsonb,
    keyword_hits     INT          NOT NULL DEFAULT 0,        -- candidates found by each method
    vector_hits      INT          NOT NULL DEFAULT 0,
    reranked         BOOLEAN      NOT NULL DEFAULT FALSE,
    rerank_fallback  TEXT,                                   -- why the reranker was skipped, if it was
    abstained        BOOLEAN      NOT NULL DEFAULT FALSE,    -- best rerank score below the threshold
    top_score        DOUBLE PRECISION,                       -- best rerank score
    -- returned results, in order: [{"chunkId", "documentId", "keywordRank", "vectorRank",
    --  "fusedRank", "rrfScore", "rerankScore"}]
    results          JSONB        NOT NULL DEFAULT '[]'::jsonb,
    timings          JSONB        NOT NULL DEFAULT '{}'::jsonb,  -- {"embedMs", "keywordMs", "vectorMs", "rerankMs"}
    latency_ms       INT          NOT NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_retrieval_log_tenant_time ON retrieval_log (tenant_id, created_at DESC);
-- "questions we could not answer" (Day 26)
CREATE INDEX idx_retrieval_log_abstained ON retrieval_log (tenant_id, created_at DESC) WHERE abstained;
