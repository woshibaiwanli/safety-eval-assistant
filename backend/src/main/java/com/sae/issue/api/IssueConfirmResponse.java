package com.sae.issue.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 确认入台账响应：IssueDto 全量字段 + 台账回执（扁平结构，与前端 {@code IssueConfirmResponse extends IssueDto} 对齐）。
 *
 * @param ledgerId        台账行 id（字符串）
 * @param replayed        幂等命中重放 / 台账已存在时为 true
 */
public record IssueConfirmResponse(
        String issueId,
        String projectId,
        String state,
        String evidenceStatus,
        String inputText,
        List<IssueDto.SlotDto> slots,
        List<IssueDto.FollowupDto> followups,
        String normalizedText,
        List<String> placeholders,
        IssueDto.ClauseRef clause,
        IssueDto.RuleRef rule,
        BigDecimal quantity,
        String unit,
        BigDecimal points,
        String pointsState,
        String calculation,
        List<String> missing,
        List<IssueDto.EvidenceDto> evidence,
        List<String> pendingEvidence,
        String sourceIssueId,
        String rejectReason,
        String voidReason,
        OffsetDateTime confirmedAt,
        int version,
        String createdBy,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        String ledgerId,
        boolean replayed) {

    public static IssueConfirmResponse of(IssueDto dto, String ledgerId, boolean replayed) {
        return new IssueConfirmResponse(dto.issueId(), dto.projectId(), dto.state(), dto.evidenceStatus(),
                dto.inputText(), dto.slots(), dto.followups(), dto.normalizedText(), dto.placeholders(),
                dto.clause(), dto.rule(), dto.quantity(), dto.unit(), dto.points(), dto.pointsState(),
                dto.calculation(), dto.missing(), dto.evidence(), dto.pendingEvidence(), dto.sourceIssueId(),
                dto.rejectReason(), dto.voidReason(), dto.confirmedAt(), dto.version(), dto.createdBy(),
                dto.createdAt(), dto.updatedAt(), ledgerId, replayed);
    }
}
