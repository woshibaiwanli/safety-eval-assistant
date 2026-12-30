package com.sae.project.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProfileCompletenessTest {

    private static EnterpriseProfile profile(String company, String industry, List<String> businessTypes,
                                             List<String> posts, List<String> equipments, List<String> systems) {
        return new EnterpriseProfile(1L, company, industry, businessTypes, "", posts, equipments, systems, "", 0, null);
    }

    @Test
    void emptyProfileIsMissingAllSixRequiredParts() {
        var missing = ProfileCompleteness.missingFields(
                profile("", "", List.of(), List.of(), List.of(), List.of()));
        assertThat(missing).containsExactly("企业/场站名称", "行业", "业态", "岗位配置", "设备特征", "制度摘要");
    }

    @Test
    void completeProfileHasNoMissingFields() {
        var missing = ProfileCompleteness.missingFields(profile(
                "示范陆上风电场（合成）", "陆上风电", List.of("风力发电"), List.of("安全员"),
                List.of("灭火器"), List.of("消防安全管理制度")));
        assertThat(missing).isEmpty();
    }

    @Test
    void onlyEmptyPartsAreReported() {
        var missing = ProfileCompleteness.missingFields(profile(
                "示范陆上风电场（合成）", "陆上风电", List.of(), List.of("安全员"), List.of(), List.of()));
        assertThat(missing).containsExactly("业态", "设备特征", "制度摘要");
    }
}
