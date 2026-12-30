package com.sae.rule.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 规则的“可编辑业务字段”集合（创建、更新合并、导入行、发布校验、差异比较共用）。
 *
 * <p>不含 id/状态/版本/发布审计字段；ruleCode 仅创建与导入时可变。</p>
 */
public record RuleInput(
        String ruleCode,
        String title,
        String ruleText,
        RuleLevel level,
        String issueType,
        Long standardVersionId,
        Long clauseId,
        ScoringUnit scoringUnit,
        CalcMode calcMode,
        BigDecimal unitPoints,
        BigDecimal rangeMin,
        BigDecimal rangeMax,
        List<StepTier> stepTiers,
        BigDecimal maxPoints,
        boolean stackable,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String sourceNote) {

    /** 从库中规则行还原入参（用于 PATCH 合并、发布校验与差异比较）。 */
    public static RuleInput from(Rule rule) {
        return new RuleInput(
                rule.ruleCode(),
                rule.title(),
                nonNull(rule.ruleText()),
                rule.level(),
                nonNull(rule.issueType()),
                rule.standardVersionId(),
                rule.clauseId(),
                rule.scoringUnit(),
                rule.calcMode(),
                rule.unitPoints(),
                rule.rangeMin(),
                rule.rangeMax(),
                rule.stepTiers() == null ? null : List.copyOf(rule.stepTiers()),
                rule.maxPoints(),
                rule.stackable(),
                rule.effectiveFrom(),
                rule.effectiveTo(),
                nonNull(rule.sourceNote()));
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
