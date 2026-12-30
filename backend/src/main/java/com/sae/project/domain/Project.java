package com.sae.project.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/** 评估项目（关联一个企业档案；enterpriseProfileVersion 用于缓存失效与"换档案看差异"）。 */
public record Project(
        long id,
        String name,
        String code,
        String industry,
        String scopeNote,
        LocalDate startDate,
        LocalDate endDate,
        long enterpriseProfileId,
        int enterpriseProfileVersion,
        int version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
