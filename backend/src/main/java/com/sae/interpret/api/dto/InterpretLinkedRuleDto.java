package com.sae.interpret.api.dto;

/** 关联评分规则摘要（仅库内已发布规则；level 为规则等级字符串，与 F1 一致；ruleVersion 形如 "V1"）。 */
public record InterpretLinkedRuleDto(String ruleId, String ruleCode, String ruleVersion, String title,
                                     String level, String summary) {
}
