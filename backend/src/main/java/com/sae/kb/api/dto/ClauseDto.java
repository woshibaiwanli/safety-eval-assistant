package com.sae.kb.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 条款出参（契约 §4.3 ClauseDto）；校对与只读查看同结构。 */
public record ClauseDto(
        String clauseId,
        String versionId,
        String documentId,
        String clauseNo,
        String clausePath,
        String title,
        String textContent,
        String textHash,
        int clauseLevel,
        String mandatory,
        String industryCode,
        List<String> domainTags,
        List<AnchorDto> anchors,
        String status,
        int sortNo,
        int version,
        OffsetDateTime updatedAt) {
}
