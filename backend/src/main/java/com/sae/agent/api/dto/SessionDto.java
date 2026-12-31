package com.sae.agent.api.dto;

import java.time.OffsetDateTime;

/**
 * 会话摘要（列表 / 详情里的 session）。ID 一律字符串；时间 +08:00。
 *
 * @param sessionId    会话 id（字符串）
 * @param title        标题
 * @param projectId    关联项目 id（可空，字符串）
 * @param modelId      最近一次运行使用的模型 id（可空）
 * @param messageCount 消息条数（USER + ASSISTANT）
 * @param createdBy    创建人用户 id（字符串）
 * @param createdAt    创建时间（+08:00）
 * @param updatedAt    最近更新时间（+08:00）
 */
public record SessionDto(String sessionId, String title, String projectId, String modelId, int messageCount,
                         String createdBy, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
}
