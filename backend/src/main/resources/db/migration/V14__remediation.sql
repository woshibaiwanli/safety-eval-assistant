-- V14：F4-1 单条整改方案（remediation + remediation_version）
--
-- 口径（m5-spec §A1）：
--   * 一个问题单同时只允许一个未删除方案（uq_remediation_issue 部分唯一索引）；
--   * mode：LIVE（问题已确认，正式）/ DRAFT_REFERENCE（未确认草稿的参考版，不回写台账）；
--   * issue_snapshot 落生成时的问题快照；corrective/preventive/extra_measures 为 F4Measure JSON 数组；
--   * 每次编辑（PATCH）写一条 remediation_version，current_version 同步 +1；
--   * 导出 docx 时记 exported_at/exported_version。

CREATE TABLE remediation (
  id BIGSERIAL PRIMARY KEY,
  issue_id BIGINT NOT NULL REFERENCES issue(id),
  project_id BIGINT NOT NULL,
  mode VARCHAR(24) NOT NULL CHECK (mode IN ('LIVE','DRAFT_REFERENCE')),
  issue_snapshot JSONB NOT NULL,
  clause_id BIGINT, clause_no VARCHAR(64),
  rule_code VARCHAR(64), severity VARCHAR(24),
  corrective JSONB NOT NULL DEFAULT '[]'::jsonb,
  preventive JSONB NOT NULL DEFAULT '[]'::jsonb,
  extra_measures JSONB NOT NULL DEFAULT '[]'::jsonb,
  current_version INTEGER NOT NULL DEFAULT 1,
  exported_at TIMESTAMPTZ, exported_version INTEGER,
  ai_call_id UUID, prompt_version VARCHAR(64), model_id VARCHAR(64),
  version INTEGER NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL REFERENCES app_user(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  deleted_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_remediation_issue ON remediation(issue_id) WHERE deleted_at IS NULL;
CREATE TABLE remediation_version (
  id BIGSERIAL PRIMARY KEY,
  remediation_id BIGINT NOT NULL REFERENCES remediation(id) ON DELETE CASCADE,
  version INTEGER NOT NULL,
  corrective JSONB NOT NULL,
  preventive JSONB NOT NULL,
  extra_measures JSONB NOT NULL,
  change_note TEXT,
  created_by BIGINT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (remediation_id, version)
);
