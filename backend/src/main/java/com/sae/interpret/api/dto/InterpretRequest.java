package com.sae.interpret.api.dto;

/** POST /api/ai/clause-interpret 请求体（全部为字符串入参；projectId/supplement 可空）。 */
public record InterpretRequest(String clauseId, String projectId, String supplement) {
}
