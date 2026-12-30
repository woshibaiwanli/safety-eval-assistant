package com.sae.kb.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 标准题录出参（契约 §4.3 DocumentDto）。
 *
 * <p>isCustomUnverified 用 @JsonProperty 显式固定 JSON 名，避免 Jackson 对 is 前缀做 bean 风格改名。</p>
 */
public record DocumentDto(
        String documentId,
        String name,
        String standardNo,
        String issuingBody,
        LocalDate publishDate,
        LocalDate effectiveDate,
        String standardLevel,
        String industryCode,
        String scope,
        String sourceUrl,
        String sourceType,
        @JsonProperty("isCustomUnverified")
        boolean isCustomUnverified,
        String lifecycleState,
        String effectStatus,
        String supersededByDocumentId,
        CurrentVersionDto currentVersion,
        int versionCount,
        int version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
