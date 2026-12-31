package com.sae.ai.api;

import java.util.List;
import java.util.Map;

/** 缺失字段/追问项（F1 恒为空数组；F3 起使用）。 */
public record AiMissingField(
        String field,
        String question,
        String why,
        String requiredFor,
        String inputType,
        List<String> options) {
}
