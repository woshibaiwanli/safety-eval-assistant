package com.sae.ai.api;

import java.util.List;

/**
 * F2 条款解读结果：{@code json} 为模型输出的原始 JSON 串，解析与 Schema/引用校验由 interpret 模块负责。
 * succeeded=false 时 json 为 null、degradeReason 非空（任何模型侧失败都不向调用方抛异常）。
 */
public record F2InterpretResult(
        boolean succeeded,
        String aiCallId,
        String promptKey,
        String promptVersion,
        String modelId,
        String json,
        String confidence,
        List<AiWarning> warnings,
        String degradeReason,
        int promptTokens,
        int completionTokens,
        long durationMs,
        boolean cacheHit) {

    public F2InterpretResult {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
