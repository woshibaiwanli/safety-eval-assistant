package com.sae.rule.api;

import java.util.List;

/**
 * 规则只读端口（供 retrieval 等模块读取“已发布且当前”的规则，不暴露写能力）。
 */
public interface RuleQueryPort {

    /** 按条款 id 批量查关联的生效规则（state=PUBLISHED AND is_current AND deleted_at IS NULL），按 rule_code 排序。 */
    List<LinkedRule> findLinkedRules(java.util.Collection<Long> clauseIds);

    /** 关联规则摘要：summary 为已格式化的中文计分口径（如“固定分 1 分/具，单条上限 2 分”）。 */
    record LinkedRule(long ruleId, String ruleCode, int ruleVersion, String title, String level, String summary) {
    }
}
