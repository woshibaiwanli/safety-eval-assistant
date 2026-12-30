package com.sae.audit.api;

import com.sae.common.api.PageQuery;
import java.time.LocalDate;

/** 审计查询条件（仅 ADMIN）。from/to 为 Asia/Shanghai 自然日，含端点。 */
public record AuditSearchQuery(
        PageQuery page,
        AuditCategory category,
        String eventType,
        Long actorId,
        String targetType,
        String targetId,
        LocalDate from,
        LocalDate to) {
}
