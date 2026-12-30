package com.sae.auth.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 管理员新建用户：initialPassword 为临时密码（须满足密码策略），新用户首次登录必须改密。
 * roles 只允许一个元素（"ADMIN" 或 "ASSESSOR"）。
 */
public record CreateUserRequest(
        @NotBlank(message = "用户名不能为空")
        @Size(min = 3, max = 32, message = "用户名长度需为 3–32")
        String username,
        @NotBlank(message = "显示名不能为空")
        @Size(max = 64, message = "显示名不能超过 64 字")
        String displayName,
        List<String> roles,
        @NotBlank(message = "初始密码不能为空")
        String initialPassword) {
}
