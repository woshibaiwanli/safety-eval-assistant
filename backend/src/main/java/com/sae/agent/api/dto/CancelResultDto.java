package com.sae.agent.api.dto;

/** POST /api/agent/runs/{runId}/cancel 响应体：{runId, state, cancelRequested:true}。 */
public record CancelResultDto(String runId, String state, boolean cancelRequested) {
}
