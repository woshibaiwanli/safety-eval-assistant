-- V12：问题单（issue）——F3 问题规范化主表
--
-- 口径（m5-spec §A1）：
--   * state 为七态状态机（DRAFT→PENDING_FACTS/AI_GENERATED→PENDING_REVIEW→CONFIRMED/REJECTED→VOIDED）；
--   * slots 按六要素键存 JSONB（time/location/object/quantity/personnel/defect/risk），
--     每槽 {"value":…,"unit":…,"source":USER_INPUT|FOLLOW_UP|ENTERPRISE_PROFILE,"explicit":true}，
--     缺失槽 = {"value":null,"source":null} 或键缺省；
--   * points/points_state 由规则引擎计算或人工核定；rule_snapshot 落挂用时的规则快照；
--   * 软删除 deleted_at；乐观锁 version。

CREATE TABLE issue (
  id BIGSERIAL PRIMARY KEY,
  project_id BIGINT NOT NULL REFERENCES project(id),
  profile_id BIGINT,
  profile_version INTEGER,
  state VARCHAR(24) NOT NULL DEFAULT 'DRAFT'
    CHECK (state IN ('DRAFT','PENDING_FACTS','AI_GENERATED','PENDING_REVIEW','CONFIRMED','REJECTED','VOIDED')),
  evidence_status VARCHAR(24) NOT NULL DEFAULT 'PENDING_EVIDENCE'
    CHECK (evidence_status IN ('PENDING_EVIDENCE','COMPLETE')),
  input_text TEXT NOT NULL,
  slots JSONB NOT NULL DEFAULT '{}'::jsonb,
  followups JSONB NOT NULL DEFAULT '[]'::jsonb,
  normalized_text TEXT,
  clause_id BIGINT,
  standard_version_id BIGINT,
  rule_id BIGINT,
  rule_code VARCHAR(64),
  rule_snapshot JSONB,
  quantity NUMERIC(12,2),
  unit VARCHAR(16),
  points NUMERIC(10,2),
  points_state VARCHAR(24) NOT NULL DEFAULT 'PENDING_SUPPLEMENT'
    CHECK (points_state IN ('CALCULATED','PENDING_MANUAL','PENDING_SUPPLEMENT','MANUAL_ADJUSTED')),
  manual_points NUMERIC(10,2),
  manual_reason TEXT,
  missing_count INTEGER NOT NULL DEFAULT 0,
  evidence JSONB NOT NULL DEFAULT '[]'::jsonb,
  pending_evidence JSONB NOT NULL DEFAULT '[]'::jsonb,
  source_issue_id BIGINT,
  reject_reason TEXT,
  void_reason TEXT,
  confirmed_by BIGINT,
  confirmed_at TIMESTAMPTZ,
  version INTEGER NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL REFERENCES app_user(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  deleted_at TIMESTAMPTZ
);
CREATE INDEX idx_issue_project_state ON issue(project_id, state) WHERE deleted_at IS NULL;
CREATE INDEX idx_issue_creator ON issue(created_by, updated_at) WHERE deleted_at IS NULL;
