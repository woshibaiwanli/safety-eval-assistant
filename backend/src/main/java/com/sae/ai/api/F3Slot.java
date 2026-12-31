package com.sae.ai.api;

/**
 * F3 六要素槽位（key ∈ time|location|object|quantity|personnel|defect|risk）。
 *
 * @param key         槽位键（六要素之一）
 * @param label       中文标签（时间/地点·设备/对象·数量/数量/人员·岗位/事项·缺陷/风险·后果）
 * @param value       槽位值（缺失为 null；数量槽为数字字符串）
 * @param unit        数量单位（PER_ITEM/PER_PLACE/PER_TIME/PER_PERSON；仅 quantity 槽有值）
 * @param source      取值来源（USER_INPUT|FOLLOW_UP|ENTERPRISE_PROFILE；缺失为 null）
 * @param explicit    是否为输入中明确出现（宁缺勿编：模糊词一律 explicit=false 且不填值）
 * @param rawEvidence 输入原文片段（可空）
 */
public record F3Slot(String key, String label, String value, String unit, String source,
                     boolean explicit, String rawEvidence) {
}
