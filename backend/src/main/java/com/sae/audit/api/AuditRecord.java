package com.sae.audit.api;

import java.util.Map;

/**
 * 一条待写入的审计事件。detail 为结构化补充信息（不含密码、哈希、Key 等敏感值）。
 * summary 是给人看的一句话（≤255 字），写入审计表时截断保护。
 */
public record AuditRecord(
        AuditCategory category,
        String type,
        Long actorId,
        String actorUsername,
        String targetType,
        String targetId,
        String summary,
        Map<String, Object> detail) {

    public static AuditRecord of(AuditCategory category, String type, Long actorId, String actorUsername,
                                 String targetType, String targetId, String summary) {
        return new AuditRecord(category, type, actorId, actorUsername, targetType, targetId, summary, null);
    }
}
