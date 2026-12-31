package com.sae.rule.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 规则只读端口（供 retrieval / issue 等模块读取“已发布且当前”的规则，不暴露写能力）。
 */
public interface RuleQueryPort {

    /** 按条款 id 批量查关联的生效规则（state=PUBLISHED AND is_current AND deleted_at IS NULL），按 rule_code 排序。 */
    List<LinkedRule> findLinkedRules(java.util.Collection<Long> clauseIds);

    /**
     * 按 id 读取单条生效规则详情（M5 问题单 DTO 组装用）；规则不存在/未发布/非现行/不在生效期返回 empty。
     * 生效口径与规则引擎一致：state='PUBLISHED' AND is_current AND deleted_at IS NULL 且生效日期范围内。
     */
    Optional<RuleDetail> findPublishedCurrentById(long ruleId);

    /** 关联规则摘要：summary 为已格式化的中文计分口径（如“固定分 1 分/具，单条上限 2 分”）。 */
    record LinkedRule(long ruleId, String ruleCode, int ruleVersion, String title, String level, String summary) {
    }

    /** 单条生效规则详情（只读快照；issue 模块组装 IssueDto.rule 引用与 IssueReadPort 使用）。 */
    record RuleDetail(long ruleId, String ruleCode, int ruleVersion, String title, String level,
                      String issueType, String scoringUnit, String calcMode,
                      BigDecimal unitPoints, BigDecimal rangeMin, BigDecimal rangeMax,
                      BigDecimal maxPoints, Long clauseId) {
    }
}
