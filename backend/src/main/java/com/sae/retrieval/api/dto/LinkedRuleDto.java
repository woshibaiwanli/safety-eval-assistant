package com.sae.retrieval.api.dto;

/** 候选条款关联的生效规则（来自 RuleQueryPort；summary 为中文计分口径，如“固定分 1 分/项，单条上限 2 分”）。 */
public record LinkedRuleDto(
        String ruleId,
        String ruleCode,
        int ruleVersion,
        String title,
        String level,
        String summary) {
}
