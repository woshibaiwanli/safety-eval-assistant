-- V15：幂等重放记录（idempotency_record）——confirm/void/copy/export 等写操作的 Idempotency-Key 24h 重放
--
-- 口径（m5-spec §A1/A2）：
--   * idem_key 主键（键规则：<scope>:<userId>:<Idempotency-Key 头>）；
--   * reserve：INSERT ... ON CONFLICT (idem_key) DO NOTHING 抢占；同 key 不同 request_hash → 409；
--     未完成（status_code 空）再次到达 → 409（相同请求正在处理中）；
--   * complete：业务成功后回填 status_code + response_body（JSONB），后续同 key 同 hash 重放首次响应；
--   * 过期清理：每小时定时 DELETE expires_at < now()（idx_idempotency_expiry 支撑）。

CREATE TABLE idempotency_record (
  idem_key VARCHAR(160) PRIMARY KEY,
  scope VARCHAR(32) NOT NULL,
  request_hash VARCHAR(64) NOT NULL,
  status_code INTEGER,
  response_body JSONB,
  created_by BIGINT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_idempotency_expiry ON idempotency_record(expires_at);
