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
}
