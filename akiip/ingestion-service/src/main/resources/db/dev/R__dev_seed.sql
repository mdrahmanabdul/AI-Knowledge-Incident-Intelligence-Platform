-- =====================================================================
-- Local development seed data (NOT a schema migration).
--
-- Flyway runs "R__" (repeatable) scripts after all versioned V__ scripts,
-- and again whenever this file changes. ON CONFLICT DO NOTHING keeps it safe to re-run.
--
-- It lives in db/dev, which only application.properties (local dev) and tests load.
-- A production deployment sets spring.flyway.locations=classpath:db/migration only.
-- =====================================================================

-- The tenant that the Keycloak realm puts into every token (tenant_id claim, Day 4).
INSERT INTO tenant (id, name, slug)
VALUES ('00000000-0000-0000-0000-000000000001', 'AKIIP Dev', 'akiip-dev')
ON CONFLICT (id) DO NOTHING;
