-- M8 Agent 化改造：会话/消息/运行/步骤 四张表 + ai_call_log.purpose 增加 AGENT_CHAT
-- 说明：全部状态落 PostgreSQL（会话记忆 = agent_message；任务状态 = agent_run + agent_step），不使用内存伪实现。

-- 1) ai_call_log.purpose CHECK 增加 AGENT_CHAT（AiPurpose 枚举同步新增）
ALTER TABLE ai_call_log DROP CONSTRAINT ck_ai_call_log_purpose;
ALTER TABLE ai_call_log ADD CONSTRAINT ck_ai_call_log_purpose CHECK (purpose IN (
    'F1_MATCH', 'F2_INTERPRET', 'F3_EXTRACT', 'F3_NORMALIZE', 'F3_FOLLOWUP', 'F4_SINGLE', 'EMBED_QUERY', 'EMBED_DOC',
    'AGENT_CHAT'));

-- 2) Agent 会话（一次会话 = 一串消息；记忆按 session 持久化）
CREATE TABLE agent_session (
    id            BIGSERIAL PRIMARY KEY,
    title         VARCHAR(200) NOT NULL,
    project_id    BIGINT REFERENCES project(id),
    created_by    BIGINT NOT NULL REFERENCES app_user(id),
    model_id      VARCHAR(128),
    message_count INTEGER NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at    TIMESTAMPTZ
);
CREATE INDEX idx_agent_session_owner ON agent_session (created_by, updated_at DESC) WHERE deleted_at IS NULL;

-- 3) 会话消息（对话上下文/记忆；role：USER 用户提问、ASSISTANT Agent 最终答复、SYSTEM 预留）
CREATE TABLE agent_message (
    id         BIGSERIAL PRIMARY KEY,
    session_id BIGINT NOT NULL REFERENCES agent_session(id) ON DELETE CASCADE,
    role       VARCHAR(16) NOT NULL CHECK (role IN ('USER', 'ASSISTANT', 'SYSTEM')),
    content    TEXT NOT NULL,
    run_id     BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_agent_message_session ON agent_message (session_id, id);

-- 4) 运行（一次提问对应一次 ReAct 执行；状态机：PENDING → RUNNING → SUCCEEDED/FAILED/CANCELLED/MAX_STEPS）
CREATE TABLE agent_run (
    id                 BIGSERIAL PRIMARY KEY,
    session_id         BIGINT NOT NULL REFERENCES agent_session(id) ON DELETE CASCADE,
    state              VARCHAR(16) NOT NULL
        CHECK (state IN ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'MAX_STEPS')),
    input_message_id   BIGINT,
    answer_message_id  BIGINT,
    final_answer       TEXT,
    error_code         VARCHAR(64),
    error_message      VARCHAR(500),
    model_id           VARCHAR(128),
    prompt_version     VARCHAR(64),
    step_count         INTEGER NOT NULL DEFAULT 0,
    total_tokens       INTEGER NOT NULL DEFAULT 0,
    cancel_requested   BOOLEAN NOT NULL DEFAULT FALSE,
    started_at         TIMESTAMPTZ,
    finished_at        TIMESTAMPTZ,
    created_by         BIGINT NOT NULL REFERENCES app_user(id),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_agent_run_session ON agent_run (session_id, id DESC);
CREATE INDEX idx_agent_run_active ON agent_run (state) WHERE state IN ('PENDING', 'RUNNING');

-- 5) 执行步骤（ReAct 轨迹：thought / 工具调用与观察 / 最终答复 / 错误）
CREATE TABLE agent_step (
    id                  BIGSERIAL PRIMARY KEY,
    run_id              BIGINT NOT NULL REFERENCES agent_run(id) ON DELETE CASCADE,
    seq                 INTEGER NOT NULL,
    thought             TEXT,
    action              VARCHAR(16) NOT NULL CHECK (action IN ('TOOL_CALL', 'FINAL', 'ERROR')),
    tool_name           VARCHAR(64),
    tool_arguments      JSONB,
    tool_result         JSONB,
    tool_success        BOOLEAN,
    observation_summary TEXT,
    duration_ms         INTEGER NOT NULL DEFAULT 0,
    error_message       VARCHAR(500),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (run_id, seq)
);
