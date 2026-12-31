package com.sae.agent.api.dto;

import java.time.OffsetDateTime;

/**
 * 运行摘要（会话详情 runs 最近 10 条）；前端按 runId 懒加载 GET /api/agent/runs/{runId} 取 steps。
 *
 * @param runId        运行 id（字符串）
 * @param state        PENDING / RUNNING / SUCCEEDED / FAILED / CANCELLED / MAX_STEPS
 * @param stepCount    步骤数
 * @param errorCode    错误码（可空）
 * @param errorMessage 错误说明（可空）
 * @param createdAt    创建时间（+08:00）
 * @param finishedAt   结束时间（可空，+08:00）
 */
public record RunBriefDto(String runId, String state, int stepCount, String errorCode, String errorMessage,
                          OffsetDateTime createdAt, OffsetDateTime finishedAt) {
}
