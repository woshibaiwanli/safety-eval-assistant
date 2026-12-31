package com.sae.ai.api;

import java.util.List;

/**
 * F4-1 单条整改生成结果（已由 ai 层完成校验并写 ai_call_log）。
 *
 * <p>succeeded=false 时三个措施列表为空、degradeReason 非空，调用方透传 503。</p>
 *
 * @param corrective   纠正措施（消除当前缺陷，Stub 固定 2 条）
 * @param preventive   预防措施（长效机制，Stub 固定 3 条；与纠正不得重复同一动作）
 * @param extraMeasures 附加措施（仅 severity=SEVERE 时 2 条，均 AI_SUGGESTION）
 * @param confidence   HIGH/MEDIUM/LOW
 */
public record F4RemediateResult(boolean succeeded, String aiCallId, String promptKey, String promptVersion,
                                String modelId, List<F4Measure> corrective, List<F4Measure> preventive,
                                List<F4Measure> extraMeasures, String confidence, List<AiWarning> warnings,
                                AiDegradeReason degradeReason, int promptTokens, int completionTokens,
                                long durationMs, boolean cacheHit) {
}
