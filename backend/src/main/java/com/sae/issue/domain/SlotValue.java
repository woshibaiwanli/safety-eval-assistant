package com.sae.issue.domain;

/**
 * 单个槽位的取值（纯 domain；落库为 slots JSONB 中该键的对象：
 * {@code {"value":…,"unit":…,"source":"USER_INPUT|FOLLOW_UP|ENTERPRISE_PROFILE","explicit":true}}）。
 *
 * @param value    槽值（字符串；数量槽为数字字符串）；缺失/未填为 null
 * @param unit     数量单位（仅数量槽使用：PER_ITEM/PER_PLACE/PER_TIME/PER_PERSON 或用户原始计量字）
 * @param source   取值来源；缺失为 null
 * @param explicit 是否为输入/回答中明确出现（宁缺勿编）
 */
public record SlotValue(String value, String unit, String source, boolean explicit) {

    /** 缺失槽（值与来源均为空）。 */
    public static SlotValue absent() {
        return new SlotValue(null, null, null, false);
    }

    /** 是否已填（去空白后非空）。 */
    public boolean present() {
        return value != null && !value.isBlank();
    }
}
