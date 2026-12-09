-- =====================================================================
-- AKIIP schema v9 (Days 21-23): incident intelligence
-- =====================================================================
-- incident: one row per incident, created by an Alertmanager webhook (deduplicated by the alert's fingerprint)
-- or by hand. Resolved incidents with a root cause and resolution are the "memory" that similar-incident search
-- (Day 21) and the copilot briefing (Day 22) draw from.
-- incident_event: the timeline (alert firing/resolved, status changes, notes, briefings, drafts).
-- incident_briefing / postmortem_draft: what the copilot generated, kept for audit and to compare versions.
-- PagerDuty / Jira remain the system of record for incidents in a real deployment (design doc §2.2).
-- ---------------------------------------------------------------------
CREATE TABLE incident (
    id                   UUID         PRIMARY KEY,
    tenant_id            UUID         NOT NULL REFERENCES tenant (id),
    source               TEXT         NOT NULL,                  -- ALERTMANAGER / MANUAL / PAGERDUTY
    external_id          TEXT,                                   -- alert fingerprint, PagerDuty id ...
    title                TEXT         NOT NULL,
    service              TEXT         NOT NULL DEFAULT 'unknown',
    severity             TEXT         NOT NULL,                  -- SEV1 .. SEV4
    status               TEXT         NOT NULL,                  -- TRIGGERED / ACKNOWLEDGED / MITIGATED / RESOLVED
    alert_name           TEXT,
    labels               JSONB        NOT NULL DEFAULT '{}'::jsonb,
    summary              TEXT,
    root_cause           TEXT,
    root_cause_category  TEXT,                                   -- CONFIG_CHANGE, CAPACITY, DEPENDENCY, CODE_BUG, ...
    resolution           TEXT,
    error_signatures     TEXT[]       NOT NULL DEFAULT '{}',     -- ERR-1042, U30, SocketTimeoutException ...
    started_at           TIMESTAMPTZ  NOT NULL,
    acknowledged_at      TIMESTAMPTZ,
    mitigated_at         TIMESTAMPTZ,
    resolved_at          TIMESTAMPTZ,
    created_by           TEXT         NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    search_tsv           TSVECTOR GENERATED ALWAYS AS (
        setweight(to_tsvector('english', akiip_search_text(
            coalesce(title, '') || ' ' || coalesce(alert_name, '') || ' ' || coalesce(service, ''))), 'A') ||
        setweight(to_tsvector('english', akiip_search_text(
            coalesce(summary, '') || ' ' || coalesce(root_cause, '') || ' ' || coalesce(resolution, ''))), 'B')
    ) STORED,
    CONSTRAINT uq_incident_external UNIQUE (tenant_id, source, external_id)
);
CREATE INDEX idx_incident_tenant_time ON incident (tenant_id, started_at DESC);
CREATE INDEX idx_incident_open ON incident (tenant_id, status) WHERE status <> 'RESOLVED';
CREATE INDEX idx_incident_search ON incident USING gin (search_tsv);
CREATE INDEX idx_incident_signatures ON incident USING gin (error_signatures);

CREATE TABLE incident_event (
    id           UUID         PRIMARY KEY,
    incident_id  UUID         NOT NULL REFERENCES incident (id) ON DELETE CASCADE,
    tenant_id    UUID         NOT NULL REFERENCES tenant (id),
    type         TEXT         NOT NULL,       -- ALERT_FIRING, ALERT_RESOLVED, STATUS_CHANGED, NOTE, BRIEFING, POSTMORTEM_DRAFT, ACTION
    actor        TEXT         NOT NULL,
    message      TEXT         NOT NULL,
    data         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_incident_event_incident ON incident_event (incident_id, at);

CREATE TABLE incident_briefing (
    id               UUID         PRIMARY KEY,
    incident_id      UUID         NOT NULL REFERENCES incident (id) ON DELETE CASCADE,
    tenant_id        UUID         NOT NULL REFERENCES tenant (id),
    content          TEXT         NOT NULL,          -- Markdown with [n] citations
    sources          JSONB        NOT NULL DEFAULT '[]'::jsonb,
    similar_incidents JSONB       NOT NULL DEFAULT '[]'::jsonb,
    recent_changes   JSONB        NOT NULL DEFAULT '[]'::jsonb,
    warnings         JSONB        NOT NULL DEFAULT '[]'::jsonb,
    model            TEXT,
    created_by       TEXT         NOT NULL,
    latency_ms       INT,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_incident_briefing_incident ON incident_briefing (incident_id, created_at DESC);

CREATE TABLE postmortem_draft (
    id                    UUID         PRIMARY KEY,
    incident_id           UUID         NOT NULL REFERENCES incident (id) ON DELETE CASCADE,
    tenant_id             UUID         NOT NULL REFERENCES tenant (id),
    content               TEXT         NOT NULL,     -- Markdown
    model                 TEXT,
    created_by            TEXT         NOT NULL,
    published_document_id UUID,                      -- set when published to the knowledge base
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_postmortem_draft_incident ON postmortem_draft (incident_id, created_at DESC);
