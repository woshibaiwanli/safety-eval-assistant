package com.sae.ai.api;

/**
 * F4 整改措施条目。
 *
 * @param action      动作描述（做什么，中文）
 * @param object      对象（针对什么设施/记录）
 * @param degree      程度（整改到什么程度）
 * @param owner       责任方（无档案信息时为【待确认责任部门】，绝不编造姓名/电话）
 * @param deadline    时限（中文表述，如"立即（24 小时内）"/"3 个工作日"）
 * @param verification 验证方式（如何确认完成）
 * @param sourceLabel BASED_ON_FACT（基于事实/条款）| AI_SUGGESTION（AI 新增建议）
 */
public record F4Measure(String action, String object, String degree, String owner,
                        String deadline, String verification, String sourceLabel) {
}
