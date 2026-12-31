package com.sae.agent.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 运行详情（GET /api/agent/runs/{runId}）。
 *
 * @param runId           运行 id（字符串）
 * @param sessionId       会话 id（字符串）
 * @param state           PENDING / RUNNING / SUCCEEDED / FAILED / CANCELLED / MAX_STEPS
 * @param input           本轮用户输入（可空）
 * @param answer          最终答复（仅 SUCCEEDED；可空）
 * @param errorCode       错误码（可空；如 SAE-AI-4005 / SAE-AGENT-4003 / SAE-AGENT-4004 / SAE-AGENT-4001）
 * @param errorMessage    错误说明（可空）
 * @param modelId         本次运行使用的模型 id（可空）
 * @param promptVersion   提示词版本（可空）
 * @param stepCount       步骤数
 * @param totalTokens     累计 token 数
 * @param cancelRequested 是否已请求取消
 * @param steps           步骤列表（seq 升序）
 * @param createdAt       创建时间（+08:00）
 * @param startedAt       开始执行时间（可空，+08:00）
 * @param finishedAt      结束时间（可空，+08:00）
 */
public record RunDetailDto(String runId, String sessionId, String state, String input, String answer,
                           String errorCode, String errorMessage, String modelId, String promptVersion,
                           int stepCount, int totalTokens, boolean cancelRequested, List<StepDto> steps,
                           OffsetDateTime createdAt, OffsetDateTime startedAt, OffsetDateTime finishedAt) {

    public RunDetailDto {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
