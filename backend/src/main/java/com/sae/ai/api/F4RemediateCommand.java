package com.sae.ai.api;

/**
 * F4-1 单条整改生成命令（调用方组装全部上下文，ai 层不查业务库）。
 *
 * @param issueRef       问题单引用标识（可空）
 * @param defect         缺陷描述（必填，非空）
 * @param location       地点/设备（可空）
 * @param objectName     涉事对象（如"灭火器"，可空）
 * @param quantityText   数量文本（如"2 具"，可空）
 * @param clauseNo       条款号（可空）
 * @param clauseTitle    条款标题（可空）
 * @param clauseExcerpt  条款原文摘录（可空，用于复述频次要求）
 * @param ruleCode       规则编码（可空）
 * @param ruleLevel      规则等级（可空，severity 缺省时按它映射时限）
 * @param ruleSummary    规则计分口径摘要（可空）
 * @param profileSummary 企业档案摘要（可空，含部门信息时作为 owner）
 * @param severity       严重等级 SEVERE|IMPORTANT|GENERAL（可空，缺省由 ruleLevel 映射）
 */
public record F4RemediateCommand(String issueRef, String defect, String location, String objectName,
                                 String quantityText, String clauseNo, String clauseTitle,
                                 String clauseExcerpt, String ruleCode, String ruleLevel,
                                 String ruleSummary, String profileSummary, String severity) {
}
