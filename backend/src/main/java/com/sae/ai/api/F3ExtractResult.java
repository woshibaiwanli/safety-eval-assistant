package com.sae.ai.api;

import java.util.List;

/**
 * F3 要素抽取结果（已由 ai 层完成"宁缺勿编"校验并写 ai_call_log）。
 *
 * <p>succeeded=false 时 slots/followups/placeholders 为空、degradeReason 非空，调用方降级为纯 DRAFT。</p>
 *
 * @param placeholders 缺失关键事实槽的中文占位符（如"【待补充：时间】"）
 * @param confidence   HIGH/MEDIUM/LOW（Stub 口径：explicit 槽 ≥3 → MEDIUM，否则 LOW）
 */
public record F3ExtractResult(boolean succeeded, String aiCallId, String promptKey, String promptVersion,
                              String modelId, List<F3Slot> slots, List<F3FollowUp> followups,
                              List<String> placeholders, String confidence, List<AiWarning> warnings,
                              AiDegradeReason degradeReason, int promptTokens, int completionTokens,
                              long durationMs, boolean cacheHit) {
}
