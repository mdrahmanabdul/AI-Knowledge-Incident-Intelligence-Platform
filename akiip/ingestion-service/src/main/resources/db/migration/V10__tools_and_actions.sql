-- =====================================================================
-- AKIIP schema v10 (Days 25-26): tool catalogue, actions with approvals, audit log
-- =====================================================================
-- tool: the MCP tools a tenant may use, synced from the MCP servers (tools/list). Admins set the risk tier,
--   who may call a tool (allowed_groups) and who may approve it (approver_groups); a sync never overwrites those.
--   Risk tiers: 0 = read-only, runs at once; 1 = changes something, the requester confirms;
--               2 = risky (restart, rollback), the requester confirms AND someone else from approver_groups approves.
-- tool_action: one requested tool call and its lifecycle
--   PENDING_CONFIRMATION -> PENDING_APPROVAL -> APPROVED -> EXECUTING -> SUCCEEDED / FAILED
--   (or REJECTED / CANCELLED / EXPIRED). Idempotency-Key makes a retried request return the same action.
-- audit_event: append-only, hash-chained per tenant: hash = SHA-256(prev_hash | event). Changing or deleting a row
--   breaks the chain, which GET /api/v1/audit/verify detects.
-- ---------------------------------------------------------------------
CREATE TABLE tool (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    name             TEXT         NOT NULL,             -- e.g. k8s.restart_deployment
    server_url       TEXT         NOT NULL,             -- MCP endpoint
    title            TEXT,
    description      TEXT,
    input_schema     JSONB        NOT NULL DEFAULT '{}'::jsonb,
    read_only        BOOLEAN      NOT NULL,
    destructive      BOOLEAN      NOT NULL DEFAULT FALSE,
    risk_tier        INT          NOT NULL,
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    allowed_groups   TEXT[]       NOT NULL DEFAULT '{}', -- empty = everyone in the tenant
    approver_groups  TEXT[]       NOT NULL DEFAULT '{}', -- tier 2: who may approve
    synced_at        TIMESTAMPTZ,
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_tool_name UNIQUE (tenant_id, name)
);

CREATE TABLE tool_action (
    id               UUID         PRIMARY KEY,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    tool_name        TEXT         NOT NULL,
    arguments        JSONB        NOT NULL DEFAULT '{}'::jsonb,
    reason           TEXT,
    risk_tier        INT          NOT NULL,
    status           TEXT         NOT NULL,
    requested_by     TEXT         NOT NULL,             -- username
    requester_subject TEXT        NOT NULL,             -- JWT sub (four-eyes check)
    idempotency_key  TEXT,
    incident_id      UUID,
    conversation_id  UUID,
    confirmed_at     TIMESTAMPTZ,
    decided_by       TEXT,
    decided_at       TIMESTAMPTZ,
    decision_comment TEXT,
    executed_by      TEXT,
    executed_at      TIMESTAMPTZ,
    result           JSONB,
    result_text      TEXT,
    error            TEXT,
    expires_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_tool_action_idempotency UNIQUE (tenant_id, requester_subject, idempotency_key)
);
CREATE INDEX idx_tool_action_tenant_status ON tool_action (tenant_id, status, created_at DESC);
CREATE INDEX idx_tool_action_pending_expiry ON tool_action (expires_at) WHERE status IN ('PENDING_CONFIRMATION', 'PENDING_APPROVAL');

CREATE TABLE audit_event (
    id          BIGSERIAL    PRIMARY KEY,
    tenant_id   UUID         NOT NULL,
    at          TIMESTAMPTZ  NOT NULL,
    actor       TEXT         NOT NULL,
    type        TEXT         NOT NULL,   -- ACTION_PROPOSED, ACTION_CONFIRMED, ACTION_APPROVED, ACTION_EXECUTED, ...
    action_id   UUID,
    details     JSONB        NOT NULL DEFAULT '{}'::jsonb,
    prev_hash   VARCHAR(64),
    hash        VARCHAR(64)  NOT NULL
);
CREATE INDEX idx_audit_event_tenant ON audit_event (tenant_id, id);
-- Day 26: the audit log is append-only for the application user too: no UPDATE / DELETE.
CREATE FUNCTION akiip_audit_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_event is append-only';
END;
$$;
CREATE TRIGGER trg_audit_append_only BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION akiip_audit_append_only();
