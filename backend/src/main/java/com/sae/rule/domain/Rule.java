package com.sae.rule.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 评分规则行（一版本一行，对应 scoring_rule；未删除的行）。
 *
 * <p>state= PUBLISHED 且 isCurrent=true 表示“当前生效版本”（同一 ruleCode 最多一行，由唯一索引兜底）。
 * snapshotJson 为发布时固化的不可变快照（jsonb 原文本），仅发布后非空。</p>
 */
public record Rule(
        long id,
        String ruleCode,
        int ruleVersion,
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
        RuleState state,
        boolean isCurrent,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String sourceNote,
        Long reviewedBy,
        OffsetDateTime reviewedAt,
        Long publishedBy,
        OffsetDateTime publishedAt,
        String snapshotJson,
        int version,
        Long createdBy,
        Long updatedBy,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
