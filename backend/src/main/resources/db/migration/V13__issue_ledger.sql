-- V13：复核台账（issue_ledger）——确认（CONFIRMED）时一问题单一台账行，作废只更新台账行不删
--
-- 口径（m5-spec §A1）：
--   * issue_id UNIQUE：确认接口用 INSERT ... ON CONFLICT (issue_id) DO NOTHING RETURNING id 实现幂等；
--   * 冗余 project_id / issue_state / points / clause_no / rule_code 等快照字段，统计与导出只读本表；
--   * 作废不删行：issue_state=VOIDED + voided_at/void_reason。

CREATE TABLE issue_ledger (
  id BIGSERIAL PRIMARY KEY,
  issue_id BIGINT NOT NULL UNIQUE REFERENCES issue(id),
  project_id BIGINT NOT NULL,
  issue_state VARCHAR(24) NOT NULL,
  points NUMERIC(10,2),
  points_state VARCHAR(24) NOT NULL,
  issue_type VARCHAR(32),
  severity VARCHAR(24),
  clause_id BIGINT,
  clause_no VARCHAR(64),
  rule_id BIGINT,
  rule_code VARCHAR(64),
  normalized_text TEXT,
  voided_at TIMESTAMPTZ,
  void_reason TEXT,
  evidence_status VARCHAR(24) NOT NULL,
  confirmed_by BIGINT NOT NULL,
  confirmed_at TIMESTAMPTZ NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_issue_ledger_project ON issue_ledger(project_id, confirmed_at);
