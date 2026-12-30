package com.sae.kb.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;

/** 文档列表里的“当前版本”摘要（LEFT JOIN standard_version is_current；没有当前版本时为 null）。 */
public record CurrentVersionDto(
        String versionId,
        String versionLabel,
        String effectStatus,
        @JsonProperty("isCurrent")
        boolean isCurrent,
        OffsetDateTime publishedAt,
        Integer publishedClauseCount,
        LocalDate effectiveDate) {
}
