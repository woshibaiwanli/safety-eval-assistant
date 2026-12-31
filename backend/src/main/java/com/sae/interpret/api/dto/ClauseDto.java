package com.sae.interpret.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 条款题录与原文（F2 解读响应第一块；quote 为条款全文；时间 +08:00）。 */
public record ClauseDto(
        String clauseId,
        String clauseNo,
        String title,
        String standardNo,
        String standardName,
        String standardVersionId,
        String versionLabel,
        String effectStatus,
        String effectiveDate,
        OffsetDateTime publishedAt,
        String mandatory,
        boolean isCustomUnverified,
        String quote,
        List<AnchorDto> anchors) {
}
