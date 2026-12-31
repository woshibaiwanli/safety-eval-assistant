package com.sae.issue.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 规范化文本组装（纯 Java、确定性、不调 LLM——m5-spec §B1 已裁决：逐句可回溯比生成式更防编造）。
 *
 * <p>口径：</p>
 * <ul>
 *   <li>按六要素固定顺序拼一句中文；<b>只用已确认事实</b>（槽值原文），不做任何定性加工
 *       （不出现"失效/不可用/必须更换"等判断词）；</li>
 *   <li>缺失的关键事实槽（time/location/object/quantity/defect）以 {@code 【待补充：X】} 内联占位；</li>
 *   <li>personnel 缺失时省略（非必填、不追问）；risk 缺失时在句尾以占位提示（可选项，便于补齐）；</li>
 *   <li>数量显示为 {@code 共 N <计量字>}；PER_* 枚举单位映射为计量字（具/处/项/次/人），
 *       用户原始计量字（如"块"）原样展示。</li>
 * </ul>
 */
public final class NormalizedComposer {

    private NormalizedComposer() {
    }

    /** 占位符前缀（与 ai Stub 占位口径一致）。 */
    public static final String PLACEHOLDER_PREFIX = "【待补充：";

    /** 组装规范化文本；slots 为当前槽位表（缺失键视为 absent）。 */
    public static String compose(Map<String, SlotValue> slots) {
        SlotValue time = slot(slots, "time");
        SlotValue location = slot(slots, "location");
        SlotValue object = slot(slots, "object");
        SlotValue quantity = slot(slots, "quantity");
        SlotValue personnel = slot(slots, "personnel");
        SlotValue defect = slot(slots, "defect");
        SlotValue risk = slot(slots, "risk");

        StringBuilder sb = new StringBuilder();
        // 时间：已确认值或占位
        sb.append(time.present() ? time.value().strip() : placeholder(SlotKeys.label("time")));
        sb.append("检查发现，");
        // 地点/设备
        sb.append(location.present() ? "在 " + location.value().strip() : placeholder(SlotKeys.label("location")));
        // 对象
        sb.append("，");
        sb.append(object.present() ? object.value().strip() : placeholder(SlotKeys.label("object")));
        // 数量（对象或数量任一存在才拼，避免空对象句）
        if (quantity.present()) {
            sb.append(" 共 ").append(quantity.value().strip());
            String unitChar = quantityUnitChar(quantity.unit());
            if (!unitChar.isEmpty()) {
                sb.append(" ").append(unitChar);
            }
        } else if (object.present()) {
            sb.append(" 共 ").append(placeholder(SlotKeys.label("quantity")));
        }
        // 事项/缺陷（关键事实）
        sb.append("，");
        sb.append(defect.present() ? defect.value().strip() : placeholder(SlotKeys.label("defect")));
        // 人员（非必填，缺省省略）
        if (personnel.present()) {
            sb.append("；涉及人员：").append(personnel.value().strip());
        }
        // 风险/后果：已确认则写值；缺失用占位提示（可选项）
        if (risk.present()) {
            sb.append("；风险后果：").append(risk.value().strip());
        } else {
            sb.append("；风险后果：").append(placeholder(SlotKeys.label("risk")));
        }
        sb.append("。");
        return sb.toString();
    }

    /** 缺失槽的占位符清单（required 全部 + risk 可选提示），按固定顺序。 */
    public static List<String> placeholders(Map<String, SlotValue> slots) {
        List<String> result = new ArrayList<>();
        for (String key : SlotKeys.ORDER) {
            boolean missing = !slot(slots, key).present();
            if (missing && (SlotKeys.isRequired(key) || "risk".equals(key))) {
                result.add(placeholder(SlotKeys.label(key)));
            }
        }
        return List.copyOf(result);
    }

    /** 缺失的关键事实槽个数（missing_count 落库口径）。 */
    public static int missingRequiredCount(Map<String, SlotValue> slots) {
        int count = 0;
        for (String key : SlotKeys.REQUIRED) {
            if (!slot(slots, key).present()) {
                count++;
            }
        }
        return count;
    }

    /** 关键事实槽是否全部齐备（extract/supplement 后决定 AI_GENERATED / PENDING_FACTS）。 */
    public static boolean requiredComplete(Map<String, SlotValue> slots) {
        return missingRequiredCount(slots) == 0;
    }

    /** 缺失槽键清单（supplement 校验"field ∈ 缺失槽"用）。 */
    public static List<String> missingKeys(Map<String, SlotValue> slots) {
        List<String> keys = new ArrayList<>();
        for (String key : SlotKeys.ORDER) {
            if (!slot(slots, key).present()) {
                keys.add(key);
            }
        }
        return List.copyOf(keys);
    }

    private static SlotValue slot(Map<String, SlotValue> slots, String key) {
        SlotValue value = slots == null ? null : slots.get(key);
        return value == null ? SlotValue.absent() : value;
    }

    private static String placeholder(String label) {
        return PLACEHOLDER_PREFIX + label + "】";
    }

    /** 数量单位展示字：PER_* 枚举 → 计量字；原始中文计量字原样；空 → 不显示。 */
    static String quantityUnitChar(String unit) {
        if (unit == null || unit.isBlank()) {
            return "";
        }
        return switch (unit) {
            case "PER_ITEM" -> "具";
            case "PER_PLACE" -> "处";
            case "PER_POINT" -> "项";
            case "PER_TIME" -> "次";
            case "PER_PERSON" -> "人";
            default -> unit.strip();
        };
    }
}
