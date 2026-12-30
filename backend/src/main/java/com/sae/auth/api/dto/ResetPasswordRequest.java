package com.sae.auth.api.dto;

import jakarta.validation.constraints.NotBlank;

/** 管理员重置密码：新密码须满足密码策略；重置后该用户旧会话立即失效且下次登录必须改密。 */
public record ResetPasswordRequest(@NotBlank(message = "新密码不能为空") String newPassword) {
}
