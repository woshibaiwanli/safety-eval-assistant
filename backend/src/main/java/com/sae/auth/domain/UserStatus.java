package com.sae.auth.domain;

/** 账号状态：ACTIVE 可登录；DISABLED 停用（登录被拒 403 SAE-AUTH-2001，旧会话立即失效）。 */
public enum UserStatus {
    ACTIVE,
    DISABLED
}
