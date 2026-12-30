package com.sae.project.domain;

import java.util.ArrayList;
import java.util.List;

/** 企业档案完整性：计算缺失的必填要素（返回给人看的中文字段名，供界面提示"档案不完整，还缺…"）。 */
public final class ProfileCompleteness {

    private ProfileCompleteness() {
    }

    public static List<String> missingFields(EnterpriseProfile profile) {
        List<String> missing = new ArrayList<>();
        if (isBlank(profile.companyName())) {
            missing.add("企业/场站名称");
        }
        if (isBlank(profile.industry())) {
            missing.add("行业");
        }
        if (profile.businessTypes() == null || profile.businessTypes().isEmpty()) {
            missing.add("业态");
        }
        if (profile.posts() == null || profile.posts().isEmpty()) {
            missing.add("岗位配置");
        }
        if (profile.equipments() == null || profile.equipments().isEmpty()) {
            missing.add("设备特征");
        }
        if (profile.systemElements() == null || profile.systemElements().isEmpty()) {
            missing.add("制度摘要");
        }
        return List.copyOf(missing);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
