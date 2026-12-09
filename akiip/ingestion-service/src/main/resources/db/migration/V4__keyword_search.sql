-- =====================================================================
-- AKIIP schema v4 (Day 10): keyword search with PostgreSQL full-text search
-- =====================================================================
-- Vector search finds chunks that MEAN the same as the question. Keyword search finds chunks
-- that contain the same WORDS, which matters for exact identifiers that embeddings blur:
-- error codes (ERR-1042, U30), alert names (UpiSwitchTimeoutHigh), hostnames, exception names.
-- query-service runs both and fuses the two rankings (Day 11).

-- ---------------------------------------------------------------------
-- 1. Text normalisation shared by documents and queries.
--    PostgreSQL's parser reads "ERR-1042" as the words "err" and "-1042" (a negative number!)
--    and drops "<VPA:5d1e9a07>" completely (it looks like an XML tag). So before parsing we:
--    - turn - _ / . : between two letters/digits into a space: ERR-1042 -> ERR 1042,
--      payments.events -> payments events, NPCI-SW-503 -> NPCI SW 503
--    - turn < and > into spaces, so redaction placeholders (Day 9) stay searchable:
--      <VPA:5d1e9a07> -> VPA 5d1e9a07. A query containing the same UPI id is redacted to the
--      same placeholder in query-service, so "who reported rahul.k@okaxis?" still matches.
--    query-service calls this same function on the question, so both sides always agree.
--    IMMUTABLE is required to use it in a generated column (same input -> same output).
-- ---------------------------------------------------------------------
CREATE FUNCTION akiip_search_text(input TEXT) RETURNS TEXT
    LANGUAGE sql IMMUTABLE PARALLEL SAFE
AS $$
    SELECT regexp_replace(coalesce(input, ''), '(?<=[[:alnum:]])[-_/.:](?=[[:alnum:]])|[<>]', ' ', 'g')
$$;

-- ---------------------------------------------------------------------
-- 2. search_tsv: the searchable words of each chunk, kept up to date by PostgreSQL itself
--    (GENERATED ... STORED is recalculated on every insert/update; ingestion code is unchanged).
--    Weights decide how much a match counts in ts_rank:
--      A (1.0)  section path ("Runbook > Diagnosis") and identifiers found by the chunker
--               (errorCodes, alertNames, exceptions in chunk.metadata)
--      B (0.4)  the chunk text and its contextual prefix (Day 27)
--    'english' stems words (timeouts -> timeout, restarting -> restart) and skips stop words.
--    Adding the column rewrites the chunk table once; fine at our size.
-- ---------------------------------------------------------------------
ALTER TABLE chunk ADD COLUMN search_tsv TSVECTOR GENERATED ALWAYS AS (
    setweight(to_tsvector('english', akiip_search_text(section_path)), 'A') ||
    setweight(to_tsvector('english', akiip_search_text(
        coalesce(metadata ->> 'errorCodes', '') || ' ' ||
        coalesce(metadata ->> 'alertNames', '') || ' ' ||
        coalesce(metadata ->> 'exceptions', ''))), 'A') ||
    setweight(to_tsvector('english', akiip_search_text(coalesce(context_prefix, '') || ' ' || content)), 'B')
) STORED;

-- GIN = inverted index: word -> chunks containing it. Makes "search_tsv @@ query" fast.
CREATE INDEX idx_chunk_search_tsv ON chunk USING gin (search_tsv);

-- Both searches only look at the current, searchable chunks of a tenant (PARENT chunks are
-- context for the LLM, not search units). This partial index serves those filters.
CREATE INDEX idx_chunk_tenant_searchable ON chunk (tenant_id, document_id)
    WHERE is_latest AND chunk_level <> 'PARENT';
