package com.sae.remediation.api.dto;

import java.util.List;

/**
 * PATCH /api/remediations/{id} 请求体（If-Match 必带）：
 * 纠正/预防/附加三组措施数组整体替换（元素结构同 F4Measure）+ 变更说明（可空，≤500 字）。
 * 任何一组为 null 表示不修改该组；空数组 = 清空该组。
 */
public record RemediationUpdateRequest(
        List<MeasureDto> corrective,
        List<MeasureDto> preventive,
        List<MeasureDto> extraMeasures,
        String changeNote) {
}
