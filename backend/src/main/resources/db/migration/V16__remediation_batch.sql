-- V16：M6 批量整改（F4-2）——file_object.kind 白名单新增 REMEDIATION_BATCH
--
-- 批量整改上传 .xlsx（模板导入）或 .docx（约定段落）作为批量任务输入（m6-spec §1）。
-- 不新增表/列：批量任务复用 job / job_item（V7），行载荷与结果存 job_item.result jsonb。

ALTER TABLE file_object DROP CONSTRAINT ck_file_object_kind;
ALTER TABLE file_object ADD CONSTRAINT ck_file_object_kind
    CHECK (kind IN ('STANDARD_DOC', 'RULE_IMPORT', 'EXPORT', 'EVIDENCE', 'OTHER', 'REMEDIATION_BATCH'));
