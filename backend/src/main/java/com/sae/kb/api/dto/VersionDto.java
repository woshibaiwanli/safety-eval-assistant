package com.sae.kb.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 标准版本出参（契约 §4.3 VersionDto）。
 *
 * <p>clauseCount = 该版本当前未删除条款数（实时统计，列表/详情/各动作返回都带）；publishedClauseCount 仅发布后非空。</p>
 */
public record VersionDto(
        String versionId,
        String documentId,
        String versionLabel,
        int versionNo,
        String effectStatus,
        @JsonProperty("isCurrent")
        boolean isCurrent,
        @JsonProperty("isCustomUnverified")
        boolean isCustomUnverified,
        LocalDate effectiveDate,
        String reviewerName,
        LocalDate reviewerDate,
        String publishedNote,
        String basedOnVersionId,
        String sourceFileId,
        String sourceFileName,
        String sourceSha256,
        Integer sourcePageCount,
        String parseState,
        String parseErrorCode,
        String parseErrorMessage,
        OffsetDateTime publishedAt,
        String publishedBy,
        Integer publishedClauseCount,
        int clauseCount,
        Integer chunkCount,
        String indexVersion,
        String supersededByVersionId,
        int version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
