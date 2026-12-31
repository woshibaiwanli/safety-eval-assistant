-- V11：条款解读笔记（interpret_note，m4-spec §3）——追加型；解读结果本身不落库，仅保存用户显式保存的笔记
--
-- 口径：
--   * project_id / profile_id 可空（无项目/无档案 → 通用版笔记）；
--   * prompt_version 记录解读时的提示词版本（f2-interpret@v1），提示词或档案版本变化即视为不同上下文；
--   * generic=true 表示通用版解读（未结合企业档案）；
--   * content 为用户保存的解读内容（≤5000 字）。

CREATE TABLE interpret_note (
  id BIGSERIAL PRIMARY KEY,
  project_id BIGINT REFERENCES project(id),
  clause_id BIGINT NOT NULL,
  standard_version_id BIGINT,
  profile_id BIGINT,
  profile_version INTEGER,
  prompt_version VARCHAR(64),
  generic BOOLEAN NOT NULL DEFAULT FALSE,
  content TEXT NOT NULL,
  created_by BIGINT NOT NULL REFERENCES app_user(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  deleted_at TIMESTAMPTZ
);
CREATE INDEX idx_interpret_note_query ON interpret_note(project_id, clause_id) WHERE deleted_at IS NULL;
