package com.sae.ledger.api.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 台账统计（契约 §B3 + 前端依赖的 pendingEvidenceCount 修订项）。
 *
 * <p>口径：作废条目始终参与统计（voidedCount 单独展示）；totalDeduction 不含作废，
 * totalDeductionIncludingVoided 含作废；pendingManualCount/pendingEvidenceCount 只统计非作废行；
 * byType/bySeverity/byClause 只统计非作废行（作废不计分）。</p>
 *
 * @param confirmedCount              已确认条数（不含作废）
 * @param voidedCount                 已作废条数
 * @param totalDeduction              扣分合计（不含作废）
 * @param totalDeductionIncludingVoided 扣分合计（含作废，仅供参考口径）
 * @param pendingManualCount          扣分状态为 PENDING_MANUAL 的条数（不含作废）
 * @param pendingEvidenceCount        证据状态为 PENDING_EVIDENCE 的条数（不含作废）
 * @param byType                      按问题类型分组 [{type,count,points}]
 * @param bySeverity                  按严重等级分组 [{severity,count,points}]
 * @param byClause                    按条款号分组 top10 [{clauseNo,count,points}]
 */
public record LedgerStatsDto(
        long confirmedCount,
        long voidedCount,
        BigDecimal totalDeduction,
        BigDecimal totalDeductionIncludingVoided,
        long pendingManualCount,
        long pendingEvidenceCount,
        List<TypeStat> byType,
        List<SeverityStat> bySeverity,
        List<ClauseStat> byClause) {

    /** 按问题类型分组：{type, count, points}。 */
    public record TypeStat(String type, long count, BigDecimal points) {
    }

    /** 按严重等级分组：{severity, count, points}。 */
    public record SeverityStat(String severity, long count, BigDecimal points) {
    }

    /** 按条款号分组 top10：{clauseNo, count, points}。 */
    public record ClauseStat(String clauseNo, long count, BigDecimal points) {
    }
}
