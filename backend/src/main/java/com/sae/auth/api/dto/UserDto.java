package com.sae.auth.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 用户管理出参（永不包含密码哈希）；不含 version（管理端接口不做 If-Match 乐观锁）。 */
public record UserDto(
        String id,
        String username,
        String displayName,
        List<String> roles,
        String status,
        boolean mustChangePassword,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
