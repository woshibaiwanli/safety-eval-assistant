package com.sae.auth.domain;

import java.time.OffsetDateTime;

/** 用户实体（仅领域与持久层内部使用；接口永不返回 passwordHash）。 */
public record AppUser(
        long id,
        String username,
        String passwordHash,
        String displayName,
        Role role,
        UserStatus status,
        boolean mustChangePassword,
        int sessionEpoch,
        int version,
        OffsetDateTime passwordChangedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    public boolean active() {
        return status == UserStatus.ACTIVE;
    }
}
