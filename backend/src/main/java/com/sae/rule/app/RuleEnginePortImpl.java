package com.sae.rule.app;

import com.sae.rule.api.RuleEnginePort;
import com.sae.rule.api.RuleScoreCommand;
import com.sae.rule.api.RuleScoreResult;
import com.sae.rule.domain.Rule;
import com.sae.rule.domain.RuleCalculator;
import com.sae.rule.domain.RuleLevel;
import com.sae.rule.infra.RuleRepository;
import java.math.BigDecimal;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 规则引擎实现（m5-spec §A5/§B2）：只读、无副作用、不写库。
 *
 * <p>规则定位优先级：{@code ruleId} → {@code ruleCode} → 按 {@code clauseId} 取唯一已发布现行规则；
 * 读取口径统一为 {@code state='PUBLISHED' AND is_current AND deleted_at IS NULL} 且生效日期范围内
 * （见 {@link RuleRepository#findPublishedCurrentById} 等方法）。定位不到或按条款命中多条（非唯一）
 * 时返回 {@code PENDING_SUPPLEMENT} + missing="无匹配规则，转人工核定"。</p>
 *
 * <p>分值计算全部委托纯函数 {@link RuleCalculator}（FIXED 截断 / RANGE 区间 / STEP 档位，
 * 口径与黄金集 deduction 子集逐条对齐，详见其类注释）。ruleSnapshot 取发布时固化的 snapshot JSONB。</p>
 */
@Service
public class RuleEnginePortImpl implements RuleEnginePort {

    private static final Logger log = LoggerFactory.getLogger(RuleEnginePortImpl.class);

    private final RuleRepository rules;
    private final ObjectMapper objectMapper;

    public RuleEnginePortImpl(RuleRepository rules, ObjectMapper objectMapper) {
        this.rules = rules;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public RuleScoreResult evaluate(RuleScoreCommand command) {
        RuleScoreCommand cmd = command == null
                ? new RuleScoreCommand(null, null, null, null, null) : command;
        Rule rule = locate(cmd);
        if (rule == null) {
            RuleCalculator.Score score = RuleCalculator.noRule();
            return new RuleScoreResult(score.pointsState(), null, null, null, score.calculation(),
                    null, null, null, null, null, null, null, score.missing());
        }
        RuleCalculator.Score score = RuleCalculator.compute(
                rule.calcMode().name(), rule.scoringUnit().name(), cmd.unit(),
                rule.unitPoints(), rule.rangeMin(), rule.rangeMax(),
                rule.stepTiers() == null ? List.of() : rule.stepTiers(), rule.maxPoints(), cmd.quantity());
        return new RuleScoreResult(score.pointsState(), score.points(), score.min(), score.max(),
                score.calculation(), rule.id(), rule.ruleCode(), String.valueOf(rule.ruleVersion()),
                rule.level().name(), severityOf(rule.level()), rule.issueType(),
                parseSnapshot(rule), score.missing());
    }

    /** 按优先级定位规则：ruleId → ruleCode → clauseId（唯一）。 */
    private Rule locate(RuleScoreCommand cmd) {
        try {
            if (cmd.ruleId() != null) {
                return rules.findPublishedCurrentById(cmd.ruleId()).orElse(null);
            }
            if (cmd.ruleCode() != null && !cmd.ruleCode().isBlank()) {
                return rules.findPublishedCurrentByCode(cmd.ruleCode().trim()).orElse(null);
            }
            if (cmd.clauseId() != null) {
                List<Rule> matched = rules.findPublishedCurrentByClauseId(cmd.clauseId());
                // 契约口径：按条款找"唯一"已发布现行规则；命中多条视为非唯一，不代选（转人工核定）
                return matched.size() == 1 ? matched.get(0) : null;
            }
        } catch (RuntimeException ex) {
            // 规则读取故障不阻断问题单主流程：降级为"无匹配规则，转人工核定"
            log.warn("规则引擎读取规则失败（按无匹配规则处理）：{}", ex.getMessage());
            return null;
        }
        return null;
    }

    /** 规则等级 → 问题严重等级（SERIOUS→IMPORTANT、CRITICAL→SEVERE，与前端字典 severities 对齐）。 */
    static String severityOf(RuleLevel level) {
        if (level == null) {
            return null;
        }
        return switch (level) {
            case GENERAL -> "GENERAL";
            case SERIOUS -> "IMPORTANT";
            case CRITICAL -> "SEVERE";
        };
    }

    /** 解析发布时固化的规则快照；缺失/损坏时构造最小快照，保证落库的 rule_snapshot 始终可用。 */
    private JsonNode parseSnapshot(Rule rule) {
        String raw = rule.snapshotJson();
        if (raw != null && !raw.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(raw);
                if (node != null && node.isObject()) {
                    return node;
                }
            } catch (RuntimeException ex) {
                log.warn("规则 {} 快照解析失败，构造最小快照：{}", rule.id(), ex.getMessage());
            }
        }
        return buildMinimalSnapshot(rule);
    }

    private JsonNode buildMinimalSnapshot(Rule rule) {
        ObjectNode node = objectMapper.createObjectNode()
                .put("ruleCode", rule.ruleCode())
                .put("ruleVersion", rule.ruleVersion())
                .put("title", rule.title())
                .put("level", rule.level().name())
                .put("scoringUnit", rule.scoringUnit().name())
                .put("calcMode", rule.calcMode().name());
        putNumberIfPresent(node, "unitPoints", rule.unitPoints());
        putNumberIfPresent(node, "rangeMin", rule.rangeMin());
        putNumberIfPresent(node, "rangeMax", rule.rangeMax());
        putNumberIfPresent(node, "maxPoints", rule.maxPoints());
        if (rule.stepTiers() != null && !rule.stepTiers().isEmpty()) {
            node.set("stepTiers", objectMapper.valueToTree(rule.stepTiers()));
        }
        return node;
    }

    private static void putNumberIfPresent(ObjectNode node, String field, BigDecimal value) {
        if (value != null) {
            node.put(field, value);
        }
    }
}
