-- =====================================================================
-- AKIIP schema v11 (Day 26): versioned prompt templates
-- =====================================================================
-- Platform admins can change the system prompt of grounded answers without a deployment (admin-service).
-- Every change is a new version; exactly one version per (tenant, name) can be active. query-service reads the
-- active ANSWER_SYSTEM prompt (cached for a minute) and falls back to its built-in default when there is none.
-- Run the golden-set evaluation (Day 18) before activating a new version.
-- ---------------------------------------------------------------------
CREATE TABLE prompt_template (
    id          UUID         PRIMARY KEY,
    tenant_id   UUID         NOT NULL REFERENCES tenant (id),
    name        TEXT         NOT NULL,              -- ANSWER_SYSTEM
    version     INT          NOT NULL,
    content     TEXT         NOT NULL,
    note        TEXT,                               -- why it changed
    active      BOOLEAN      NOT NULL DEFAULT FALSE,
    created_by  TEXT         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_prompt_version UNIQUE (tenant_id, name, version)
);
CREATE UNIQUE INDEX uq_prompt_active ON prompt_template (tenant_id, name) WHERE active;
