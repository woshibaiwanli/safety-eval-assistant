package com.sae.agent.api.dto;

import java.time.OffsetDateTime;

/**
 * 会话消息（agent_message 一行）。
 *
 * @param messageId 消息 id（字符串）
 * @param role      USER / ASSISTANT / SYSTEM
 * @param content   消息正文
 * @param runId     关联的运行 id（USER 消息为 null；ASSISTANT 消息指向产出它的 run，字符串）
 * @param createdAt 创建时间（+08:00）
 */
public record MessageDto(String messageId, String role, String content, String runId, OffsetDateTime createdAt) {
}
