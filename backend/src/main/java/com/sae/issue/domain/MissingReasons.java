package com.sae.issue.domain;

import java.util.List;

/**
 * 扣分阻断原因（DTO missing 字段）的读侧推导（纯 Java）。
 *
 * <p>issue 表没有独立的 missing 列：读取时按落库的 points_state / quantity / unit / 规则快照中的
 * 计分单位确定性地重导出，与规则引擎（{@code rule.domain.RuleCalculator}）写入时口径一致。
 * 因模块边界白名单（issue 只允许依赖 rule.api），这里保留一份同步的窄口径单位别名表（修改须两边同步）。</p>
 */
public final class MissingReasons {

    private MissingReasons() {
    }

    /** 计分单位别名表（与 RuleCalculator.UNIT_ALIASES 保持一致）。 */
    private static final java.util.Map<String, java.util.Set<String>> UNIT_ALIASES = java.util.Map.of(
            "PER_ITEM", java.util.Set.of("PER_ITEM", "具", "每具"),
            "PER_PLACE", java.util.Set.of("PER_PLACE", "处", "每处"),
            "PER_POINT", java.util.Set.of("PER_POINT", "项", "每项"),
            "PER_TIME", java.util.Set.of("PER_TIME", "次", "每次"),
            "PER_PERSON", java.util.Set.of("PER_PERSON", "人", "每人"));

    private static final java.util.Map<String, String> UNIT_CHARS = java.util.Map.of(
            "PER_ITEM", "具", "PER_PLACE", "处", "PER_POINT", "项",
            "PER_TIME", "次", "PER_PERSON", "人");

    /**
     * 推导阻断原因清单（仅 PENDING_SUPPLEMENT 有值）。
     *
     * @param pointsState   落库扣分状态
     * @param hasRule       是否挂用了生效规则（rule_id/rule_code/clause 任一路径命中）
     * @param ruleUnit      规则计分单位（来自规则快照 scoringUnit；无规则为 null）
     * @param quantityRaw   数量槽原始值（null=缺失）
     * @param quantityValid 数量是否合法（非空且 ≥0）
     * @param unit          问题单携带的计分单位
     */
    public static List<String> derive(String pointsState, boolean hasRule, String ruleUnit,
                                      String quantityRaw, boolean quantityValid, String unit) {
        if (!"PENDING_SUPPLEMENT".equals(pointsState)) {
            return List.of();
        }
        if (!hasRule) {
            return List.of("无匹配规则，转人工核定");
        }
        if (quantityRaw == null || quantityRaw.isBlank()) {
            return List.of("数量缺失");
        }
        if (!quantityValid) {
            return List.of("数量缺失", "数量不能为负数");
        }
        if (!unitMatches(unit, ruleUnit)) {
            return List.of("计分单位不匹配：规则按" + unitChar(ruleUnit) + "计");
        }
        // 理论不可达：写入口径保证 PENDING_SUPPLEMENT 必有原因；兜底提示人工核定
        return List.of("扣分待定，请人工核定或补充信息");
    }

    private static boolean unitMatches(String commandUnit, String ruleUnit) {
        if (commandUnit == null || commandUnit.isBlank() || ruleUnit == null) {
            return false;
        }
        java.util.Set<String> aliases = UNIT_ALIASES.get(ruleUnit.trim().toUpperCase(java.util.Locale.ROOT));
        return aliases != null && aliases.contains(commandUnit.trim());
    }

    private static String unitChar(String ruleUnit) {
        if (ruleUnit == null) {
            return "项";
        }
        return UNIT_CHARS.getOrDefault(ruleUnit.trim().toUpperCase(java.util.Locale.ROOT), "项");
    }
}
