package com.sae.rule.infra;

import com.sae.rule.domain.StepTier;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * 规则只读查询（供 {@code rule.app.RuleQueryPortImpl} 使用）：只查 state=PUBLISHED AND is_current AND deleted_at IS NULL
 * 的生效规则，按 rule_code（再按 id）排序；step_tiers 以 ::text 读出后反序列化。
 */
@Repository
public class RuleQueryRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public RuleQueryRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    /** 规则关联行（含格式化摘要所需的原始分值字段）。 */
    public record LinkedRuleRow(
            long ruleId,
            String ruleCode,
            int ruleVersion,
            String title,
            String level,
            String clauseIdText,
            String scoringUnit,
            String calcMode,
            BigDecimal unitPoints,
            BigDecimal rangeMin,
            BigDecimal rangeMax,
            List<StepTier> stepTiers,
            BigDecimal maxPoints) {
    }

    /** 按条款 id 批量查已发布且当前的规则（clauseIds 为空返回空列表）。 */
    public List<LinkedRuleRow> findPublishedCurrentByClauseIds(Collection<Long> clauseIds) {
        if (clauseIds == null || clauseIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT id, rule_code, rule_version, title, level, clause_id::text AS clause_id_text,
                               scoring_unit, calc_mode, unit_points, range_min, range_max,
                               step_tiers::text AS step_tiers, max_points
                          FROM scoring_rule
                         WHERE clause_id IN (:clauseIds) AND state = 'PUBLISHED' AND is_current AND deleted_at IS NULL
                         ORDER BY rule_code, id
                        """)
                .param("clauseIds", clauseIds)
                .query((rs, rowNum) -> new LinkedRuleRow(
                        rs.getLong("id"),
                        rs.getString("rule_code"),
                        rs.getInt("rule_version"),
                        rs.getString("title"),
                        rs.getString("level"),
                        rs.getString("clause_id_text"),
                        rs.getString("scoring_unit"),
                        rs.getString("calc_mode"),
                        rs.getBigDecimal("unit_points"),
                        rs.getBigDecimal("range_min"),
                        rs.getBigDecimal("range_max"),
                        RuleJson.fromStepTiersJson(objectMapper, rs.getString("step_tiers")),
                        rs.getBigDecimal("max_points")))
                .list();
    }

    /**
     * 单条生效规则详情（issue 模块组装 DTO 用）：与规则引擎同口径
     * （PUBLISHED + is_current + 未删除 + 生效日期范围内）；不可用返回 null。
     */
    public RuleDetailRow findPublishedCurrentById(long ruleId) {
        return jdbc.sql("""
                        SELECT id, rule_code, rule_version, title, level, issue_type,
                               clause_id::text AS clause_id_text, scoring_unit, calc_mode,
                               unit_points, range_min, range_max, max_points
                          FROM scoring_rule
                         WHERE id = :ruleId AND state = 'PUBLISHED' AND is_current AND deleted_at IS NULL
                           AND (effective_from IS NULL OR effective_from <= CURRENT_DATE)
                           AND (effective_to IS NULL OR effective_to >= CURRENT_DATE)
                        """)
                .param("ruleId", ruleId)
                .query((rs, rowNum) -> {
                    String clauseIdText = rs.getString("clause_id_text");
                    return new RuleDetailRow(
                            rs.getLong("id"),
                            rs.getString("rule_code"),
                            rs.getInt("rule_version"),
                            rs.getString("title"),
                            rs.getString("level"),
                            rs.getString("issue_type"),
                            clauseIdText == null ? null : Long.valueOf(clauseIdText),
                            rs.getString("scoring_unit"),
                            rs.getString("calc_mode"),
                            rs.getBigDecimal("unit_points"),
                            rs.getBigDecimal("range_min"),
                            rs.getBigDecimal("range_max"),
                            rs.getBigDecimal("max_points"));
                })
                .optional()
                .orElse(null);
    }

    /** 单条规则详情行（与 {@link LinkedRuleRow} 独立：含 issue_type，不含阶梯档）。 */
    public record RuleDetailRow(long ruleId, String ruleCode, int ruleVersion, String title, String level,
                                String issueType, Long clauseId, String scoringUnit, String calcMode,
                                BigDecimal unitPoints, BigDecimal rangeMin, BigDecimal rangeMax,
                                BigDecimal maxPoints) {
    }
}
