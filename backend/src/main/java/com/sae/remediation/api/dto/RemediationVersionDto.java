package com.sae.remediation.api.dto;

import java.time.OffsetDateTime;

/** 整改方案版本历史条目。 */
public record RemediationVersionDto(
        int version,
        String changeNote,
        OffsetDateTime createdAt,
        String createdBy) {
}
