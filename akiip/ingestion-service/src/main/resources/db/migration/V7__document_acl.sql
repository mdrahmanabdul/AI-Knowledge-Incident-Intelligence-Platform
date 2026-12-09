-- =====================================================================
-- AKIIP schema v7 (Day 17): who may read a document
-- =====================================================================
-- allowed_groups lists the Keycloak groups whose members may find and read the document.
-- Empty (the default, and every document uploaded before Day 17) = everyone in the tenant.
--
-- Search applies it in SQL (query-service PgChunkSearchAdapter): a chunk is only returned when its
-- document is unrestricted or shares at least one group with the caller's token. The citation preview
-- (GET /api/v1/chunks/{id}) checks it again. Changing it (PUT /api/v1/documents/{id}/acl) takes effect on
-- the next search: no re-indexing, because the rule is evaluated at query time.
-- ---------------------------------------------------------------------
ALTER TABLE document ADD COLUMN allowed_groups TEXT[] NOT NULL DEFAULT '{}';
CREATE INDEX idx_document_allowed_groups ON document USING gin (allowed_groups);
