-- =====================================================================
-- AKIIP schema v6 (Days 15-16): conversations, messages, feedback
-- =====================================================================
-- A conversation is one chat thread of one user. Every question and every answer is a message.
-- Assistant messages keep what is needed to explain the answer later: the standalone question that was
-- searched (follow-ups are rewritten, Day 15), the retrieval_log row of that search, the citations, and
-- the quality signals of Day 14 (groundedness, confidence).
--
-- Privacy: message content is stored as the user typed it for USER messages (the user's own history),
-- but standalone_question is the redacted text that was searched and sent to the model.
-- ---------------------------------------------------------------------
CREATE TABLE conversation (
    id            UUID         PRIMARY KEY,
    tenant_id     UUID         NOT NULL REFERENCES tenant (id),
    user_subject  TEXT         NOT NULL,                 -- JWT "sub" of the owner
    title         TEXT         NOT NULL,
    incident_id   UUID,                                  -- Day 22: a conversation about an incident
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_conversation_owner ON conversation (tenant_id, user_subject, updated_at DESC);

CREATE TABLE message (
    id                   UUID         PRIMARY KEY,
    conversation_id      UUID         NOT NULL REFERENCES conversation (id) ON DELETE CASCADE,
    tenant_id            UUID         NOT NULL REFERENCES tenant (id),
    role                 TEXT         NOT NULL,          -- USER / ASSISTANT
    content              TEXT         NOT NULL,
    standalone_question  TEXT,                           -- ASSISTANT: the (rewritten, redacted) question searched
    retrieval_log_id     UUID,                           -- ASSISTANT: the search behind the answer
    abstained            BOOLEAN      NOT NULL DEFAULT FALSE,
    abstain_reason       TEXT,
    confidence           TEXT,                           -- HIGH / MEDIUM / LOW / NONE
    groundedness         DOUBLE PRECISION,
    citations            JSONB        NOT NULL DEFAULT '[]'::jsonb,
    warnings             JSONB        NOT NULL DEFAULT '[]'::jsonb,
    model                TEXT,
    prompt_tokens        INT,
    completion_tokens    INT,
    latency_ms           INT,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_message_conversation ON message (conversation_id, created_at);
CREATE INDEX idx_message_tenant_time ON message (tenant_id, created_at DESC);

-- One rating per user per answer; a second rating replaces the first.
CREATE TABLE message_feedback (
    id            UUID         PRIMARY KEY,
    message_id    UUID         NOT NULL REFERENCES message (id) ON DELETE CASCADE,
    tenant_id     UUID         NOT NULL REFERENCES tenant (id),
    user_subject  TEXT         NOT NULL,
    rating        TEXT         NOT NULL,                 -- UP / DOWN
    reasons       TEXT[]       NOT NULL DEFAULT '{}',    -- WRONG, INCOMPLETE, OUTDATED, BAD_CITATION, NOT_RELEVANT, HELPFUL ...
    comment       TEXT,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_message_feedback_user UNIQUE (message_id, user_subject)
);
CREATE INDEX idx_message_feedback_tenant ON message_feedback (tenant_id, created_at DESC);
