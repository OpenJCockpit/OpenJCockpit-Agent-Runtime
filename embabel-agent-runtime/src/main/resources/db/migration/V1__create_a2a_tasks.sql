-- A2A tasks of non-blocking message/send runs (polled with tasks/get, stopped with tasks/cancel).
-- Portable SQL: runs on PostgreSQL and on H2 (mock/standalone profiles, tests).
CREATE TABLE a2a_tasks (
    id                VARCHAR(36)              NOT NULL PRIMARY KEY,
    tenant_id         VARCHAR(128)             NOT NULL,
    owner_subject     VARCHAR(256)             NOT NULL,
    agent_id          VARCHAR(128)             NOT NULL,
    context_id        VARCHAR(256)             NOT NULL,
    -- submitted | working | completed | failed | canceled
    state             VARCHAR(16)              NOT NULL,
    -- set while a task is still working but asked to stop: CANCEL_REQUESTED | RUNTIME_SHUTDOWN
    stopping_reason   VARCHAR(32),
    stop_requested_at TIMESTAMP WITH TIME ZONE,
    -- the runtime instance executing the task; it refreshes heartbeat_at while the task is active
    instance_id       VARCHAR(64)              NOT NULL,
    heartbeat_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    result_text       TEXT,
    agent_version     VARCHAR(64),
    content_hash      VARCHAR(128),
    trace_id          VARCHAR(64),
    error_code        INTEGER,
    error_message     VARCHAR(256),
    error_reason      VARCHAR(64)
);

CREATE INDEX a2a_tasks_instance_state_idx ON a2a_tasks (instance_id, state);
CREATE INDEX a2a_tasks_state_heartbeat_idx ON a2a_tasks (state, heartbeat_at);
CREATE INDEX a2a_tasks_state_updated_idx ON a2a_tasks (state, updated_at);
