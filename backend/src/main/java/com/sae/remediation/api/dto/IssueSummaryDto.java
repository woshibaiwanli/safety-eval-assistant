package com.sae.remediation.api.dto;

import java.math.BigDecimal;

/** 问题单摘要（生成时来自快照；severity 取规则等级 GENERAL/IMPORTANT/SEVERE）。 */
public record IssueSummaryDto(
        String state,
        String normalizedText,
        String clauseNo,
        String ruleCode,
        BigDecimal points,
        String severity) {
}
