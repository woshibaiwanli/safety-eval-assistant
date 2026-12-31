package com.sae.agent.api.dto;

/**
 * POST /api/agent/sessions 入参（均可空）。
 *
 * @param title     会话标题（≤200 字；缺省/空白为「新会话」）
 * @param projectId 关联项目 id（数字字符串；可选，不存在 → 404 SAE-AGENT-2001）
 */
public record CreateSessionRequest(String title, String projectId) {
}
