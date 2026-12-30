package com.sae.batch.api;

import java.time.OffsetDateTime;
import java.util.Map;

/** 任务出参（GET /api/jobs、GET /api/jobs/{jobId}、提交返回 202 均用同一结构）。 */
public record JobDto(
        String jobId,
        String type,
        String state,
        int progressDone,
        int progressTotal,
        int attempt,
        int maxAttempts,
        String errorCode,
        String errorMessage,
        boolean cancelRequested,
        Map<String, Object> result,
        OffsetDateTime createdAt,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt) {
}
