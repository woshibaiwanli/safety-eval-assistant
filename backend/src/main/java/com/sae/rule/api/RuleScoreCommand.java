package com.sae.rule.api;

import java.math.BigDecimal;

/**
 * 规则引擎计分命令（issue 模块组装，ai/规则引擎不查业务库）。
 *
 * @param ruleId   规则 id（优先；为 null 时看 ruleCode，再看 clauseId）
 * @param ruleCode 规则编码（可空）
 * @param clauseId 条款 id（ruleId/ruleCode 都缺时按条款找唯一已发布现行规则；可空）
 * @param quantity 数量（可空；null/≤0 → PENDING_SUPPLEMENT + missing=["数量缺失"]）
 * @param unit     计分单位（可空；与规则计分单位不匹配 → PENDING_SUPPLEMENT）
 */
public record RuleScoreCommand(Long ruleId, String ruleCode, Long clauseId,
                               BigDecimal quantity, String unit) {
}
