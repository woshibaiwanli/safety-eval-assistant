package com.sae.ledger.api.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * 台账条目（契约 §B3）：ID 为字符串、时间 +08:00。
 *
 * @param ledgerId       台账 ID
 * @param issueId        问题单 ID
 * @param issueState     问题单状态（CONFIRMED / VOIDED）
 * @param projectId      项目 ID
 * @param confirmedAt    确认时间（+08:00）
 * @param voidedAt       作废时间（未作废为 null）
 * @param voidReason     作废原因（未作废为 null）
 * @param issueType      问题类型
 * @param severity       严重等级
 * @param clauseNo       条款号
 * @param ruleCode       规则编码
 * @param points         扣分（未定分为 null）
 * @param pointsState    扣分状态
 * @param evidenceStatus 证据状态
 * @param normalizedText 规范描述
 */
public record LedgerDto(
        String ledgerId,
        String issueId,
        String issueState,
        String projectId,
        OffsetDateTime confirmedAt,
        OffsetDateTime voidedAt,
        String voidReason,
        String issueType,
        String severity,
        String clauseNo,
        String ruleCode,
        BigDecimal points,
        String pointsState,
        String evidenceStatus,
        String normalizedText) {
}
