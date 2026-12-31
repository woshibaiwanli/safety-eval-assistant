-- V10：修正 ai_call_log.status 列宽（V8 的 varchar(24) 装不下契约要求的 REJECTED_INSUFFICIENT_EVIDENCE，30 字符）
-- 只放宽列宽，不改 CHECK 白名单；已有数据不受影响。

ALTER TABLE ai_call_log
    ALTER COLUMN status TYPE varchar(32);
