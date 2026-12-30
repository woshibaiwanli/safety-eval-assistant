package com.sae.audit.api;

import java.time.OffsetDateTime;

/** 审计事件出参。detail 为 JSON 节点（写入时是 Map，读出时反序列化为 JSON 对象）。 */
public record AuditEventDto(
        String id,
        String eventCategory,
        String eventType,
        Long actorId,
        String actorUsername,
        String targetType,
        String targetId,
        String summary,
        Object detail,
        String traceId,
        OffsetDateTime createdAt) {
}
