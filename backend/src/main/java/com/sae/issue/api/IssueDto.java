package com.sae.issue.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 问题单出参（m5-spec §B1 IssueDto）：JSON 驼峰、ID 字符串、时间统一 +08:00（由应用服务转换后填入）。
 *
 * @param slots           六要素槽位（固定 7 键全量返回，缺失槽 value/source 为 null）
 * @param followups       追问表单（缺失槽生成）
 * @param placeholders    缺失槽占位符（如"【待补充：时间】"）
 * @param missing         扣分阻断原因清单（points_state=PENDING_SUPPLEMENT 时非空）
 * @param calculation     可追溯的中文计算式（人工核定/待补充时为对应说明）
 */
public record IssueDto(
        String issueId,
        String projectId,
        String state,
        String evidenceStatus,
        String inputText,
        List<SlotDto> slots,
        List<FollowupDto> followups,
        String normalizedText,
        List<String> placeholders,
        ClauseRef clause,
        RuleRef rule,
        BigDecimal quantity,
        String unit,
        BigDecimal points,
        String pointsState,
        String calculation,
        List<String> missing,
        List<EvidenceDto> evidence,
        List<String> pendingEvidence,
        String sourceIssueId,
        String rejectReason,
        String voidReason,
        OffsetDateTime confirmedAt,
        int version,
        String createdBy,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    /** 六要素槽位。 */
    public record SlotDto(String key, String label, String value, String unit, String source, boolean explicit) {
    }

    /** 追问项。 */
    public record FollowupDto(String field, String label, String why, String inputType,
                              boolean required, String options) {
    }

    /** 挂用条款摘要。 */
    public record ClauseRef(String clauseId, String clauseNo, String title, String standardNo,
                            String versionLabel, String effectStatus) {
    }

    /** 挂用规则摘要（分值口径字段来自规则详情/快照）。 */
    public record RuleRef(String ruleId, String ruleCode, int ruleVersion, String title, String unit,
                          String scoreMode, BigDecimal unitPrice, BigDecimal lower, BigDecimal upper,
                          BigDecimal cap, String level, String severity) {
    }

    /** 证据条目。 */
    public record EvidenceDto(int no, String description, OffsetDateTime addedAt) {
    }
}
