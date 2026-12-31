package com.sae.rule.api;

import java.math.BigDecimal;
import java.util.List;

/**
 * 规则引擎端口（M5 契约，本文件只定义契约与语义；实现归 backend-issue 的 {@code rule.app.RuleEnginePortImpl}，
 * 纯函数计算归 {@code rule.domain.RuleCalculator}）。调用方：issue 模块（extract/supplement/PATCH 重算扣分）。
 */
public interface RuleEnginePort {

    /**
     * 按命令计算扣分。读取条件：规则表满足 {@code state='PUBLISHED' AND is_current AND deleted_at IS NULL
     * AND 生效日期范围内}；本方法只读、不写库、无副作用。
     *
     * <p>语义（m5-spec §A5，实现必须逐条满足）：</p>
     * <ul>
     *   <li>规则定位：{@code ruleId} 优先；其次 {@code ruleCode}；都缺时按 {@code clauseId} 找唯一已发布现行规则；
     *       无匹配规则 → 返回 {@code pointsState=PENDING_SUPPLEMENT} + missing=["无匹配规则，转人工核定"]；</li>
     *   <li>FIXED：{@code points = min(unitPrice * quantity, capPerItem)}（单条上限截断），pointsState=CALCULATED；</li>
     *   <li>RANGE：{@code min = lower * quantity, max = upper * quantity, points = null,
     *       pointsState = PENDING_MANUAL}（人工在区间内选择，绝不代选）；</li>
     *   <li>STEP：按档计算（第 n 档单价 × 该档内次数），受单条上限约束；</li>
     *   <li>quantity 为 null/≤0 → {@code PENDING_SUPPLEMENT} + missing=["数量缺失"]；</li>
     *   <li>unit 与规则计分单位不匹配 → {@code PENDING_SUPPLEMENT} + missing=["计分单位不匹配：规则按 X 计"]；</li>
     *   <li>calculation 为可追溯的中文计算式（如“1 分/项 × 2 项 = 2 分；单条上限 2 分”）；
     *       未定分时给出区间/原因说明，不得出现具体分值断言；</li>
     *   <li>ruleSnapshot 落规则挂用时的快照（JsonNode）；missing 为阻断计算的原因清单（空=可计算）。</li>
     * </ul>
     */
    RuleScoreResult evaluate(RuleScoreCommand command);
}
