package com.sae.agent.api.dto;

/**
 * POST /api/agent/chat 入参。
 *
 * @param sessionId 会话 id（可空；缺省则新建会话）
 * @param message   用户问题（去空白后 1..2000 字，上限取 sae.agent.max-input-length）
 * @param projectId 关联项目 id（可空，数字字符串）
 */
public record ChatRequest(String sessionId, String message, String projectId) {
}
