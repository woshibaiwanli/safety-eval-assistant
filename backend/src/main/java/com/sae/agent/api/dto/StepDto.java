package com.sae.agent.api.dto;

import java.time.OffsetDateTime;

/**
 * ReAct 执行步骤（agent_step 一行）。
 *
 * @param seq                步骤序号（从 1 递增）
 * @param thought            模型推理（可空）
 * @param action             TOOL_CALL / FINAL / ERROR
 * @param toolName           工具名（仅 TOOL_CALL）
 * @param toolArguments      工具参数（JSON 值：对象 / null）
 * @param toolSuccess        工具是否成功（仅 TOOL_CALL）
 * @param toolResult         工具观察结果（JSON 值：对象 / null）
 * @param observationSummary 摘要（观察结果前 120 字 / FINAL 为答复前 120 字 / ERROR 为错误摘要）
 * @param durationMs         工具耗时（毫秒）
 * @param errorMessage       错误消息（可空）
 * @param createdAt          创建时间（+08:00）
 */
public record StepDto(int seq, String thought, String action, String toolName, Object toolArguments,
                      Boolean toolSuccess, Object toolResult, String observationSummary, int durationMs,
                      String errorMessage, OffsetDateTime createdAt) {
}
