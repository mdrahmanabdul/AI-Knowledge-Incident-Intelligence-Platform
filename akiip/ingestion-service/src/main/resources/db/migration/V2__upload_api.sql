-- =====================================================================
-- AKIIP schema v2 (Day 5): upload API
-- =====================================================================

-- An upload job processes exactly one document version. Linking them lets
-- GET /api/v1/ingestion-jobs/{id} show which document the job is about, and lets
-- a duplicate upload return the job that originally processed the same content.
ALTER TABLE ingestion_job
    ADD COLUMN document_version_id UUID REFERENCES document_version (id) ON DELETE SET NULL;

CREATE INDEX idx_ingestion_job_version ON ingestion_job (document_version_id);

-- SHA-256 dedupe looks up versions by hash across the whole tenant
-- ("is this exact file already the current version of any document?").
CREATE INDEX idx_document_version_content_hash ON document_version (content_hash);
