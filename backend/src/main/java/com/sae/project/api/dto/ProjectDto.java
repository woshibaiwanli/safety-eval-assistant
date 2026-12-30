package com.sae.project.api.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** 项目出参（id 与 enterpriseProfileId 为字符串；时间带 +08:00 偏移）。 */
public record ProjectDto(
        String id,
        String name,
        String code,
        String industry,
        String scopeNote,
        LocalDate startDate,
        LocalDate endDate,
        String enterpriseProfileId,
        int enterpriseProfileVersion,
        int version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
