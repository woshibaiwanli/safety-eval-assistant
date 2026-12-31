package com.sae.ai.api;

import java.util.List;

/**
 * F1 重排结果（已由 ai 层做完 Schema 与引用校验并写 ai_call_log）。
 * succeeded=false 时 items 为空、degradeReason 非空；调用方据此降级为 NOT_GENERATED（候选仍返回，排序用 RRF）。
 */
public record F1RerankResult(
        boolean succeeded,
        String aiCallId,
        String promptKey,
        String promptVersion,
        String modelId,
        List<F1RerankItem> items,
        String confidence,
        List<AiWarning> warnings,
        AiDegradeReason degradeReason,
        int promptTokens,
        int completionTokens,
        long durationMs,
        boolean cacheHit) {
}
