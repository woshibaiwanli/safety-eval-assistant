package com.sae.audit.api;

/** 审计事件大类：SECURITY（登录/会话/改密等安全事件）、BUSINESS（业务变更）、SYSTEM（系统任务）。 */
public enum AuditCategory {
    SECURITY,
    BUSINESS,
    SYSTEM
}
