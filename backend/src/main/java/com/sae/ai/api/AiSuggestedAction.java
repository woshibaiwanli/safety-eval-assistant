package com.sae.ai.api;

import java.util.Map;

/** 建议动作：由后端确定性生成（不由模型产出）；code 为枚举码，label 为中文文案，params 可选。 */
public record AiSuggestedAction(String code, String label, Map<String, Object> params) {

    public static AiSuggestedAction of(String code, String label) {
        return new AiSuggestedAction(code, label, Map.of());
    }
}
