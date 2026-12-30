package com.sae.auth.domain;

/**
 * 会话里保存的已认证主体。sessionEpoch 用于改密/停用/角色变更/重置密码后的旧会话即时失效：
 * 每次请求与数据库中的 app_user.session_epoch 比较，不一致即 401。
 */
public record SaePrincipal(
        long userId,
        String username,
        String displayName,
        Role role,
        boolean mustChangePassword,
        int sessionEpoch) {

    public String authority() {
        return "ROLE_" + role.name();
    }
}
