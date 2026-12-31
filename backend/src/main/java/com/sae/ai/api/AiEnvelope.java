package com.sae.ai.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 统一 AI 响应信封（F1–F4 共用，字段名不得改）。数组字段永不为 null。
 * degraded=true 时 degradeReason 必填；AI 失败但仍有确定性产物时 aiStatus=NOT_GENERATED。
 */
public record AiEnvelope(
        AiStatus aiStatus,
        String aiCallId,
        String purpose,
        String promptVersion,
        String modelId,
        String confidence,
        List<AiCitation> citations,
        List<AiMissingField> missingFields,
        List<AiWarning> warnings,
        List<AiSuggestedAction> suggestedActions,
        boolean degraded,
        String degradeReason,
        OffsetDateTime generatedAt) {

    public static AiEnvelope of(AiStatus status, String aiCallId, String purpose, String promptVersion,
                                String modelId, String confidence, List<AiCitation> citations,
                                List<AiWarning> warnings, List<AiSuggestedAction> suggestedActions,
                                boolean degraded, String degradeReason, OffsetDateTime generatedAt) {
        return new AiEnvelope(status, aiCallId, purpose, promptVersion, modelId, confidence,
                citations == null ? List.of() : List.copyOf(citations),
                List.of(), warnings == null ? List.of() : List.copyOf(warnings),
                suggestedActions == null ? List.of() : List.copyOf(suggestedActions),
                degraded, degradeReason, generatedAt);
    }

    /** 便于检索响应补充参数（当前 F1 只使用空 map）。 */
    public static Map<String, Object> emptyParams() {
        return Map.of();
    }
}
