package com.sae.auth.domain;

/** 角色：单租户内部工具只分两类；存入 app_user.role（CHECK 约束）。 */
public enum Role {
    ADMIN,
    ASSESSOR
}
