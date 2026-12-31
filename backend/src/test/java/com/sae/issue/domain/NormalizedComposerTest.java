package com.sae.issue.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 规范化文本组装单测：只用已确认事实、缺失关键槽内联占位、不调 LLM（m5-spec §B1 裁决口径）。 */
class NormalizedComposerTest {

    private static SlotValue value(String v, String source) {
        return new SlotValue(v, null, source, true);
    }

    @Test
    void 全要素齐备时拼一句中文() {
        Map<String, SlotValue> slots = new LinkedHashMap<>();
        slots.put("time", value("2026-06-01", "USER_INPUT"));
        slots.put("location", value("机舱", "USER_INPUT"));
        slots.put("object", value("灭火器", "USER_INPUT"));
        slots.put("quantity", new SlotValue("2", "PER_ITEM", "FOLLOW_UP", true));
        slots.put("defect", value("压力表超压", "USER_INPUT"));

        String text = NormalizedComposer.compose(slots);
        assertThat(text)
                .startsWith("2026-06-01")
                .contains("在 机舱")
                .contains("灭火器 共 2 具")
                .contains("压力表超压")
                .endsWith("。")
                // 只含已确认事实：不出现定性词
                .doesNotContain("失效").doesNotContain("不可用").doesNotContain("必须更换");
        assertThat(NormalizedComposer.placeholders(slots))
                .containsExactly("【待补充：风险/后果】"); // risk 缺失给句尾占位提示
        assertThat(NormalizedComposer.requiredComplete(slots)).isTrue();
        assertThat(NormalizedComposer.missingRequiredCount(slots)).isZero();
    }

    @Test
    void 缺失槽以占位符内联且不编造() {
        Map<String, SlotValue> slots = new LinkedHashMap<>();
        slots.put("object", value("灭火器", "USER_INPUT"));
        slots.put("defect", value("软管开裂", "USER_INPUT"));

        String text = NormalizedComposer.compose(slots);
        assertThat(text)
                .contains("【待补充：时间】")
                .contains("【待补充：地点/设备】")
                .contains("【待补充：数量】")
                .contains("软管开裂");
        assertThat(NormalizedComposer.placeholders(slots))
                .contains("【待补充：时间】", "【待补充：地点/设备】", "【待补充：数量】")
                // risk 缺失也给占位提示，personnel 不给
                .contains("【待补充：风险/后果】")
                .noneMatch(p -> p.contains("人员"));
        assertThat(NormalizedComposer.requiredComplete(slots)).isFalse();
        assertThat(NormalizedComposer.missingRequiredCount(slots)).isEqualTo(3);
        assertThat(NormalizedComposer.missingKeys(slots))
                .containsExactly("time", "location", "quantity", "personnel", "risk");
    }

    @Test
    void 数量为0时正常展示且人员与风险可选() {
        Map<String, SlotValue> slots = new LinkedHashMap<>();
        slots.put("time", value("2026-06-01", "USER_INPUT"));
        slots.put("location", value("塔筒平台", "USER_INPUT"));
        slots.put("object", value("护栏", "USER_INPUT"));
        slots.put("quantity", new SlotValue("0", "PER_TIME", "FOLLOW_UP", true));
        slots.put("personnel", value("运维", "USER_INPUT"));
        slots.put("defect", value("护栏缺失", "USER_INPUT"));
        slots.put("risk", value("坠落", "USER_INPUT"));

        String text = NormalizedComposer.compose(slots);
        assertThat(text).contains("共 0 次").contains("涉及人员：运维").contains("风险后果：坠落");
        assertThat(NormalizedComposer.placeholders(slots)).isEmpty();
    }

    @Test
    void 原始计量字原样展示() {
        Map<String, SlotValue> slots = new LinkedHashMap<>();
        slots.put("time", value("2026-06-01", "USER_INPUT"));
        slots.put("location", value("机舱", "USER_INPUT"));
        slots.put("object", value("灭火器", "USER_INPUT"));
        slots.put("quantity", new SlotValue("2", "块", "USER_INPUT", true));
        slots.put("defect", value("压力异常", "USER_INPUT"));
        assertThat(NormalizedComposer.compose(slots)).contains("共 2 块");
    }

    @Test
    void 空槽表全占位() {
        String text = NormalizedComposer.compose(Map.of());
        assertThat(text)
                .contains("【待补充：时间】")
                .contains("【待补充：事项/缺陷】");
        assertThat(NormalizedComposer.missingRequiredCount(Map.of())).isEqualTo(5);
    }
}
