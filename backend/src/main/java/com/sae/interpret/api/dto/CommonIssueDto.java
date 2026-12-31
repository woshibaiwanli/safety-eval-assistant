package com.sae.interpret.api.dto;

/** 高频问题与误区：source ∈ RULE_KB | AI_INFERENCE；AI_INFERENCE 时 ruleCode 为 null。 */
public record CommonIssueDto(String text, String source, String ruleCode) {
}
