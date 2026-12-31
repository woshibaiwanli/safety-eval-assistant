package com.sae.ai.api.dto;

import java.time.OffsetDateTime;

/**
 * AI 调用记录详情：列表项全部字段 + requestExcerpt / responseExcerpt / errorMessage / traceId。
 */
public record AiCallDetailDto(
        String aiCallId,
        String purpose,
        Long actorId,
        String modelName,
        String promptKey,
        String promptVersion,
        String status,
        boolean cacheHit,
        int retryCount,
        int promptTokens,
        int completionTokens,
        int totalTokens,
        int durationMs,
        String errorCode,
        String refType,
        String refId,
        OffsetDateTime createdAt,
        String requestExcerpt,
        String responseExcerpt,
        String errorMessage,
        String traceId) {
}
