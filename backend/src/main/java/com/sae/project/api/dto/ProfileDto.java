package com.sae.project.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 企业档案出参；missingFields 为缺失必填要素的中文标签列表（空数组表示完整）。 */
public record ProfileDto(
        String id,
        String projectId,
        String companyName,
        String industry,
        List<String> businessTypes,
        String scaleNote,
        List<String> posts,
        List<String> equipments,
        List<String> systemElements,
        String remark,
        List<String> missingFields,
        int version,
        OffsetDateTime updatedAt) {
}
