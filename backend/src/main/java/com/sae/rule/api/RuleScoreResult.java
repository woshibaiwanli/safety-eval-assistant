package com.sae.rule.api;

import java.math.BigDecimal;
import java.util.List;

/**
 * 规则引擎计分结果（只读快照；实现归 backend-issue，语义见 {@link RuleEnginePort#evaluate}）。
 *
 * @param pointsState  CALCULATED|PENDING_MANUAL|PENDING_SUPPLEMENT
 * @param points       最终扣分（null=未定，如 RANGE/数量缺失）
 * @param min          区间下界（RANGE：lower*quantity；FIXED 与 points 相同；未定可为 null）
 * @param max          区间上界（RANGE：upper*quantity；其余可 null）
 * @param calculation  可追溯的中文计算式（如“1 分/项 × 2 项 = 2 分；单条上限 2 分”）
 * @param ruleId       命中的规则 id（无匹配规则为 null）
 * @param ruleCode     命中的规则编码（可 null）
 * @param ruleVersion  命中的规则版本（可 null）
 * @param level        规则等级（GENERAL/SERIOUS/CRITICAL，可 null）
 * @param severity     严重等级（GENERAL/IMPORTANT/SEVERE，可 null）
 * @param issueType    问题类型（COMPLIANCE/MANAGEMENT/SITE，可 null）
 * @param ruleSnapshot 规则挂用时的快照（JSON；无匹配规则为 null）
 * @param missing      阻断计算的原因清单（如“数量缺失”“计分单位不匹配：规则按 X 计”“无匹配规则，转人工核定”；空=可计算）
 */
public record RuleScoreResult(String pointsState, BigDecimal points, BigDecimal min, BigDecimal max,
                              String calculation, Long ruleId, String ruleCode, String ruleVersion,
                              String level, String severity, String issueType,
                              tools.jackson.databind.JsonNode ruleSnapshot, List<String> missing) {
}
