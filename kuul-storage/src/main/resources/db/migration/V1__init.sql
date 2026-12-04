-- kuul core schema (data-model.md §3). Timestamps are ISO-8601 UTC text.

CREATE TABLE sessions (
    session_id     TEXT PRIMARY KEY,
    tenant_id      TEXT NOT NULL DEFAULT 'default',
    profile_name   TEXT NOT NULL,
    channel        TEXT NOT NULL CHECK (channel IN ('cli', 'rest')),
    user_id        TEXT NOT NULL,
    status         TEXT NOT NULL CHECK (status IN ('active', 'archived')),
    messages_json  TEXT NOT NULL DEFAULT '[]',
    context_json   TEXT,
    created_at     TEXT NOT NULL,
    last_active_at TEXT NOT NULL,
    archived_at    TEXT
);

-- at most one active CLI session per (user, profile): the CLI finds "the current session" by
-- that pair; REST always addresses sessions by id and may keep several active
CREATE UNIQUE INDEX ux_sessions_active_cli
    ON sessions (user_id, profile_name) WHERE status = 'active' AND channel = 'cli';

CREATE INDEX ix_sessions_status_last_active ON sessions (status, last_active_at);

CREATE TABLE tool_invocations (
    invocation_id TEXT PRIMARY KEY,
    session_id    TEXT,
    trace_id      TEXT NOT NULL,
    profile_name  TEXT NOT NULL,
    tool_name     TEXT NOT NULL,
    params_json   TEXT,
    status        TEXT NOT NULL CHECK (status IN
                      ('completed', 'failed', 'timeout', 'denied', 'not_found', 'invalid')),
    result        TEXT,
    error         TEXT,
    attempts      INTEGER NOT NULL,
    duration_ms   INTEGER NOT NULL,
    created_at    TEXT NOT NULL
);

CREATE INDEX ix_tool_invocations_session ON tool_invocations (session_id);
CREATE INDEX ix_tool_invocations_trace ON tool_invocations (trace_id);

CREATE TABLE llm_calls (
    call_id           TEXT PRIMARY KEY,
    session_id        TEXT,
    trace_id          TEXT NOT NULL,
    profile_name      TEXT,
    provider          TEXT NOT NULL,
    model             TEXT NOT NULL,
    prompt_tokens     INTEGER,
    completion_tokens INTEGER,
    latency_ms        INTEGER NOT NULL,
    status            TEXT NOT NULL CHECK (status IN ('ok', 'error')),
    error             TEXT,
    created_at        TEXT NOT NULL
);

CREATE INDEX ix_llm_calls_session ON llm_calls (session_id);
CREATE INDEX ix_llm_calls_trace ON llm_calls (trace_id);
