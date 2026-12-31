package com.sae.audit.api;

/** 审计事件类型常量（落 audit_event.event_type；只追加，命名 UPPER_SNAKE）。 */
public final class AuditActions {

    private AuditActions() {
    }

    // 认证与会话
    public static final String AUTH_LOGIN_SUCCESS = "AUTH_LOGIN_SUCCESS";
    public static final String AUTH_LOGIN_FAILED = "AUTH_LOGIN_FAILED";
    public static final String AUTH_LOGIN_BLOCKED = "AUTH_LOGIN_BLOCKED";
    public static final String AUTH_LOGOUT = "AUTH_LOGOUT";
    public static final String AUTH_PASSWORD_CHANGED = "AUTH_PASSWORD_CHANGED";

    // 用户管理
    public static final String USER_CREATED = "USER_CREATED";
    public static final String USER_UPDATED = "USER_UPDATED";
    public static final String USER_PASSWORD_RESET = "USER_PASSWORD_RESET";

    // 项目与企业档案
    public static final String PROJECT_CREATED = "PROJECT_CREATED";
    public static final String PROJECT_UPDATED = "PROJECT_UPDATED";
    public static final String PROFILE_UPDATED = "PROFILE_UPDATED";

    // 文件
    public static final String FILE_UPLOADED = "FILE_UPLOADED";

    // 知识库（标准题录 / 版本 / 条款 / 解析 / 发布 / 停用）
    public static final String KB_DOCUMENT_CREATED = "KB_DOCUMENT_CREATED";
    public static final String KB_DOCUMENT_UPDATED = "KB_DOCUMENT_UPDATED";
    public static final String KB_VERSION_CREATED = "KB_VERSION_CREATED";
    public static final String KB_VERSION_UPDATED = "KB_VERSION_UPDATED";
    public static final String KB_PARSE_SUBMITTED = "KB_PARSE_SUBMITTED";
    public static final String KB_PARSE_FINISHED = "KB_PARSE_FINISHED";
    public static final String KB_CLAUSE_CREATED = "KB_CLAUSE_CREATED";
    public static final String KB_CLAUSE_UPDATED = "KB_CLAUSE_UPDATED";
    public static final String KB_CLAUSE_DELETED = "KB_CLAUSE_DELETED";
    public static final String KB_CLAUSE_SPLIT = "KB_CLAUSE_SPLIT";
    public static final String KB_CLAUSE_MERGED = "KB_CLAUSE_MERGED";
    public static final String KB_CLAUSE_TAGS_APPLIED = "KB_CLAUSE_TAGS_APPLIED";
    public static final String KB_VERSION_PUBLISHED = "KB_VERSION_PUBLISHED";
    public static final String KB_VERSION_DEACTIVATED = "KB_VERSION_DEACTIVATED";
    public static final String KB_VERSION_REINDEXED = "KB_VERSION_REINDEXED";

    // 评分规则
    public static final String RULE_CREATED = "RULE_CREATED";
    public static final String RULE_UPDATED = "RULE_UPDATED";
    public static final String RULE_DELETED = "RULE_DELETED";
    public static final String RULE_VERSION_CREATED = "RULE_VERSION_CREATED";
    public static final String RULE_PUBLISHED = "RULE_PUBLISHED";
    public static final String RULE_DISABLED = "RULE_DISABLED";
    public static final String RULE_IMPORTED = "RULE_IMPORTED";

    // 检索与 AI（M3）
    public static final String RETRIEVAL_FEEDBACK_CREATED = "RETRIEVAL_FEEDBACK_CREATED";
    public static final String RETRIEVAL_INDEX_REQUESTED = "RETRIEVAL_INDEX_REQUESTED";

    // 条款解读（M4）
    public static final String INTERPRET_NOTE_CREATED = "INTERPRET_NOTE_CREATED";

    // 异步任务与演示数据
    public static final String JOB_CANCELLED = "JOB_CANCELLED";
    public static final String DEMO_DATA_IMPORTED = "DEMO_DATA_IMPORTED";

    // 问题单（M5）
    public static final String ISSUE_CREATED = "ISSUE_CREATED";
    public static final String ISSUE_EXTRACTED = "ISSUE_EXTRACTED";
    public static final String ISSUE_SUPPLEMENTED = "ISSUE_SUPPLEMENTED";
    public static final String ISSUE_UPDATED = "ISSUE_UPDATED";
    public static final String ISSUE_SCORE_MANUAL = "ISSUE_SCORE_MANUAL";
    public static final String ISSUE_SUBMITTED_REVIEW = "ISSUE_SUBMITTED_REVIEW";
    public static final String ISSUE_CONFIRMED = "ISSUE_CONFIRMED";
    public static final String ISSUE_REJECTED = "ISSUE_REJECTED";
    public static final String ISSUE_VOIDED = "ISSUE_VOIDED";
    public static final String ISSUE_COPIED = "ISSUE_COPIED";
    public static final String ISSUE_EVIDENCE_ADDED = "ISSUE_EVIDENCE_ADDED";

    // 整改方案（M5/M6）
    public static final String REMEDIATION_GENERATED = "REMEDIATION_GENERATED";
    public static final String REMEDIATION_UPDATED = "REMEDIATION_UPDATED";
    public static final String REMEDIATION_EXPORTED = "REMEDIATION_EXPORTED";
    public static final String REMEDIATION_BATCH_SUBMITTED = "REMEDIATION_BATCH_SUBMITTED";

    // 复核台账（M5）
    public static final String LEDGER_EXPORTED = "LEDGER_EXPORTED";

    // Agent（M8）
    public static final String AGENT_RUN_FINISHED = "AGENT_RUN_FINISHED";
}
