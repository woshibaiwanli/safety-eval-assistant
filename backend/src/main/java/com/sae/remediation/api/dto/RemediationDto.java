package com.sae.remediation.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 整改方案（m5-spec §B4 RemediationDto）：
 * 模式 LIVE（正式）/ DRAFT_REFERENCE（草稿参考，未入台账，不回写台账）；
 * draftReference 为前端提示位（mode=DRAFT_REFERENCE 时恒 true）。
 */
public record RemediationDto(
        String remediationId,
        String issueId,
        String projectId,
        String mode,
        boolean draftReference,
        IssueSummaryDto issue,
        List<MeasureDto> corrective,
        List<MeasureDto> preventive,
        List<MeasureDto> extraMeasures,
        int currentVersion,
        List<RemediationVersionDto> versions,
        String aiCallId,
        String promptVersion,
        String modelId,
        OffsetDateTime exportedAt,
        Integer exportedVersion,
        int version,
        String createdBy,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
