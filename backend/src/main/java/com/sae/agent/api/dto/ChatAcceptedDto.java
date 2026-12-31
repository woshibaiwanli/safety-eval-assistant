package com.sae.agent.api.dto;

/** POST /api/agent/chat 202 响应体：{sessionId, runId, state:"PENDING"}。 */
public record ChatAcceptedDto(String sessionId, String runId, String state) {
}
