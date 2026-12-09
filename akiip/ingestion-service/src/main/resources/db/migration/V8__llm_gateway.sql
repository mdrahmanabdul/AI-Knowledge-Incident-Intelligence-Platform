-- =====================================================================
-- AKIIP schema v8 (Day 20): LLM gateway usage log and response cache
-- =====================================================================
-- llm_usage: one row per request to llm-gateway-service. Basis of the daily quotas (sum of today's tokens
-- per tenant / per user) and of the usage and cost dashboard (admin-service, Day 26). Append-only.
-- llm_cache: identical, deterministic requests (same tenant, model, prompt, settings) reuse the earlier answer.
-- The key is a SHA-256 that includes the tenant id, so cached answers never cross tenants.
-- ---------------------------------------------------------------------
CREATE TABLE llm_usage (
    id                 BIGSERIAL    PRIMARY KEY,
    tenant_id          UUID         NOT NULL,
    user_subject       TEXT         NOT NULL,
    purpose            TEXT         NOT NULL,          -- ANSWER, REWRITE, BRIEFING, POSTMORTEM, CONTEXT ...
    model              TEXT         NOT NULL,
    prompt_tokens      INT          NOT NULL DEFAULT 0,
    completion_tokens  INT          NOT NULL DEFAULT 0,
    cached             BOOLEAN      NOT NULL DEFAULT FALSE,
    status             TEXT         NOT NULL,          -- OK / CACHED / FALLBACK / ERROR
    error              TEXT,
    latency_ms         INT          NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_llm_usage_tenant_time ON llm_usage (tenant_id, created_at);
CREATE INDEX idx_llm_usage_user_time ON llm_usage (tenant_id, user_subject, created_at);

CREATE TABLE llm_cache (
    cache_key          VARCHAR(64)  PRIMARY KEY,
    tenant_id          UUID         NOT NULL,
    model              TEXT         NOT NULL,
    response           TEXT         NOT NULL,
    prompt_tokens      INT,
    completion_tokens  INT,
    hits               INT          NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at         TIMESTAMPTZ  NOT NULL
);
CREATE INDEX idx_llm_cache_expiry ON llm_cache (expires_at);
