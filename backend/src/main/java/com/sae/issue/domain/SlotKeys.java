package com.sae.issue.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 六要素槽位键常量：顺序、必填集合与中文标签（与 IssueDto.label 映射及 ai F3Slot key 对齐）。 */
public final class SlotKeys {

    private SlotKeys() {
    }

    /** 固定展示顺序（时间 → 地点 → 对象 → 数量 → 人员 → 事项 → 风险）。 */
    public static final List<String> ORDER =
            List.of("time", "location", "object", "quantity", "personnel", "defect", "risk");

    /** 关键事实槽（缺失阻断提交复核；risk 明确可缺）。 */
    public static final Set<String> REQUIRED = Set.of("time", "location", "object", "quantity", "defect");

    /** 中文标签（m5-spec §B1）。 */
    public static final Map<String, String> LABELS = Map.of(
            "time", "时间",
            "location", "地点/设备",
            "object", "对象/数量",
            "quantity", "数量",
            "personnel", "人员/岗位",
            "defect", "事项/缺陷",
            "risk", "风险/后果");

    /** 槽位中文标签；未知键回退为键本身。 */
    public static String label(String key) {
        return LABELS.getOrDefault(key, key);
    }

    /** 是否关键事实槽。 */
    public static boolean isRequired(String key) {
        return REQUIRED.contains(key);
    }
}
