package com.sae.ai.api.dto;

import java.time.OffsetDateTime;

/**
 * AI 调用记录列表项（不含请求/响应摘录，避免列表接口带出大字段）。
 *
 * <p>字段严格按 m3-spec §2.2：aiCallId / purpose / actorId / modelName / promptKey / promptVersion / status /
 * cacheHit / retryCount / promptTokens / completionTokens / totalTokens / durationMs / errorCode / refType / refId / createdAt。</p>
 */
public record AiCallDto(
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
        OffsetDateTime createdAt) {
}
