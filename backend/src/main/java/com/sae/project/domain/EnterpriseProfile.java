package com.sae.project.domain;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 企业档案（行业/业态/规模设备/部门岗位/制度摘要）：被项目复用，供 F2 解读与 F4 整改做场景化。
 * 所有字段允许为空（新建项目时为空档案），缺失字段由 {@link ProfileCompleteness} 计算并提示。
 */
public record EnterpriseProfile(
        long id,
        String companyName,
        String industry,
        List<String> businessTypes,
        String scaleNote,
        List<String> posts,
        List<String> equipments,
        List<String> systemElements,
        String remark,
        int version,
        OffsetDateTime updatedAt) {
}
