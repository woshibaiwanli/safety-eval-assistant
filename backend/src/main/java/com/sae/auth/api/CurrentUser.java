package com.sae.auth.api;

import java.util.List;

/** 当前登录用户（/api/auth/me、/login 共用）。userId 为字符串；roles 数组（M1 恒为 1 个元素）。 */
public record CurrentUser(
        String userId,
        String username,
        String displayName,
        List<String> roles,
        boolean mustChangePassword,
        int sessionEpoch) {
}
