package com.sae.ai.api;

/**
 * F2 条款解读命令：全部为字符串入参（ai 不依赖 kb/rule，上下文由调用方组装传入）。
 *
 * @param clauseId           条款 id（数字字符串）
 * @param clauseNo           条款号（如 SYN-LXFD-04-001）
 * @param clauseTitle        条款标题
 * @param standardNo         标准编号
 * @param standardName       标准名称
 * @param clauseText         条款原文全文（quote 校验的基准）
 * @param profileSummary     企业档案摘要（可为空字符串；为空表示无档案 → 通用版）
 * @param linkedRulesSummary 关联评分规则摘要（可为空字符串）
 * @param supplement         用户补充说明（可为空字符串）
 */
public record F2InterpretCommand(
        String clauseId,
        String clauseNo,
        String clauseTitle,
        String standardNo,
        String standardName,
        String clauseText,
        String profileSummary,
        String linkedRulesSummary,
        String supplement) {
}
