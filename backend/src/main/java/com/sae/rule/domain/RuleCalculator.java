package com.sae.rule.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 规则扣分纯函数计算器（m5-spec §A5/§B2 语义；无 Spring/JDBC/JSON，可独立单测）。
 *
 * <p>口径要点（与黄金集 {@code golden-set.jsonl} deduction 子集逐条对齐）：</p>
 * <ul>
 *   <li>FIXED：{@code points = min(unitPoints × quantity, maxPoints)}（单条上限截断），CALCULATED；</li>
 *   <li>RANGE：{@code min = rangeMin × quantity, max = rangeMax × quantity}，points=null、PENDING_MANUAL
 *       ——区间分不受单条上限截断（黄金集 d-010：2 具 → 2–4 分，规则上限 2 不生效）；</li>
 *   <li>STEP：数量落入的档位整档计分（{@code points = 该档 points}，受单条上限约束）
 *       ——黄金集 R-STEP-001：1–2 次 → 2 分、3 次及以上 → 4 分；</li>
 *   <li>quantity = 0 → CALCULATED 0 分（0 件问题不扣分，黄金集 d-008/d-015）；
 *       quantity 为负或缺失 → PENDING_SUPPLEMENT（数量缺失）；</li>
 *   <li>单位不匹配 → PENDING_SUPPLEMENT + missing（"计分单位不匹配：规则按 X 计"）；
 *       计量单位别名表为窄口径：具/每具→PER_ITEM、处→PER_PLACE、次→PER_TIME、人→PER_PERSON、项→PER_POINT，
 *       其余（块/台/根等）一律视为不匹配（黄金集 d-020/d-021 要求"2 块/3 台"对按具计的规则阻断）；</li>
 *   <li>无规则 → PENDING_SUPPLEMENT + missing（"无匹配规则，转人工核定"）。</li>
 * </ul>
 */
public final class RuleCalculator {

    private RuleCalculator() {
    }

    /** 计算结果（pointsState ∈ CALCULATED / PENDING_MANUAL / PENDING_SUPPLEMENT）。 */
    public record Score(String pointsState, BigDecimal points, BigDecimal min, BigDecimal max,
                        String calculation, List<String> missing) {

        public static Score pendingSupplement(String calculation, List<String> missing) {
            return new Score("PENDING_SUPPLEMENT", null, null, null, calculation, List.copyOf(missing));
        }
    }

    /** 计分单位 → 展示用计量字（计算式文本与单位不匹配提示共用）。 */
    private static final Map<String, String> UNIT_CHARS = Map.of(
            "PER_ITEM", "具",
            "PER_PLACE", "处",
            "PER_POINT", "项",
            "PER_TIME", "次",
            "PER_PERSON", "人");

    /** 计分单位的合法别名（窄口径，见类注释）。 */
    private static final Map<String, Set<String>> UNIT_ALIASES = Map.of(
            "PER_ITEM", Set.of("PER_ITEM", "具", "每具"),
            "PER_PLACE", Set.of("PER_PLACE", "处", "每处"),
            "PER_POINT", Set.of("PER_POINT", "项", "每项"),
            "PER_TIME", Set.of("PER_TIME", "次", "每次"),
            "PER_PERSON", Set.of("PER_PERSON", "人", "每人"));

    /** 无匹配规则：转人工核定。 */
    public static Score noRule() {
        return Score.pendingSupplement("未挂用生效评分规则，需人工核定扣分",
                List.of("无匹配规则，转人工核定"));
    }

    /**
     * 纯计算入口。入参全部来自已读取的规则行与命令（不查库）。
     *
     * @param calcMode   FIXED / RANGE / STEP
     * @param ruleUnit   规则计分单位（ScoringUnit 枚举名；可为 null 视为不匹配）
     * @param commandUnit 问题单携带的计分单位（可为 PER_ITEM 枚举名或中文计量字）
     */
    public static Score compute(String calcMode, String ruleUnit, String commandUnit,
                                BigDecimal unitPoints, BigDecimal rangeMin, BigDecimal rangeMax,
                                List<StepTier> stepTiers, BigDecimal maxPoints, BigDecimal quantity) {
        // ① 数量缺失 / 非法 → 阻断（0 允许：0 件问题计 0 分）
        if (quantity == null) {
            return Score.pendingSupplement("扣分待定：数量缺失，补充数量后自动计算", List.of("数量缺失"));
        }
        if (quantity.signum() < 0) {
            return Score.pendingSupplement("扣分待定：数量不能为负数，请修正后重新计算",
                    List.of("数量缺失", "数量不能为负数"));
        }
        // ② 计分单位匹配校验
        if (!unitMatches(commandUnit, ruleUnit)) {
            return Score.pendingSupplement(
                    "扣分待定：计分单位不匹配，规则按" + unitChar(ruleUnit) + "计分",
                    List.of("计分单位不匹配：规则按" + unitChar(ruleUnit) + "计"));
        }
        // ③ 数量为 0：统一计 0 分（黄金集 d-008/d-015 口径）
        if (quantity.signum() == 0) {
            return new Score("CALCULATED", BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    BigDecimal.ZERO, null, "数量为 0，本条计 0 分", List.of());
        }
        return switch (calcMode == null ? "" : calcMode) {
            case "FIXED" -> fixed(unitPoints, maxPoints, quantity, ruleUnit);
            case "RANGE" -> range(rangeMin, rangeMax, quantity, ruleUnit);
            case "STEP" -> step(stepTiers, maxPoints, quantity, ruleUnit);
            default -> Score.pendingSupplement("规则计算方式未知（" + calcMode + "），转人工核定",
                    List.of("规则计算方式未知，转人工核定"));
        };
    }

    /** 单位匹配：命令单位为空/不识别 → 不匹配；枚举名或别名命中 → 匹配。 */
    public static boolean unitMatches(String commandUnit, String ruleUnit) {
        if (commandUnit == null || commandUnit.isBlank() || ruleUnit == null) {
            return false;
        }
        Set<String> aliases = UNIT_ALIASES.get(ruleUnit.trim().toUpperCase(Locale.ROOT));
        return aliases != null && aliases.contains(commandUnit.trim());
    }

    /** 计分单位展示字（未知单位回退为"该项"）。 */
    public static String unitChar(String ruleUnit) {
        if (ruleUnit == null) {
            return "项";
        }
        return UNIT_CHARS.getOrDefault(ruleUnit.trim().toUpperCase(Locale.ROOT), "项");
    }

    /** FIXED：单件分 × 数量，单条上限截断。 */
    private static Score fixed(BigDecimal unitPoints, BigDecimal maxPoints, BigDecimal quantity, String ruleUnit) {
        BigDecimal price = unitPoints == null ? BigDecimal.ZERO : unitPoints;
        BigDecimal raw = price.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
        BigDecimal points = raw;
        String capNote = "";
        if (maxPoints != null && raw.compareTo(maxPoints) > 0) {
            points = maxPoints.setScale(2, RoundingMode.HALF_UP);
        }
        if (maxPoints != null) {
            capNote = "；单条上限 " + stripZero(maxPoints) + " 分";
        }
        String calculation = stripZero(price) + " 分/" + unitChar(ruleUnit) + " × " + stripZero(quantity)
                + " " + unitChar(ruleUnit) + " = " + stripZero(points) + " 分"
                + (raw.compareTo(points) != 0 ? "（上限截断）" : "") + capNote;
        return new Score("CALCULATED", points, points, null, calculation, List.of());
    }

    /** RANGE：区间下界/上界 × 数量，不受单条上限截断，需人工在区间内选择。 */
    private static Score range(BigDecimal rangeMin, BigDecimal rangeMax, BigDecimal quantity, String ruleUnit) {
        BigDecimal min = (rangeMin == null ? BigDecimal.ZERO : rangeMin).multiply(quantity)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal max = (rangeMax == null ? min : rangeMax).multiply(quantity)
                .setScale(2, RoundingMode.HALF_UP);
        String calculation = stripZero(quantity) + " " + unitChar(ruleUnit) + " × "
                + stripZero(rangeMin == null ? BigDecimal.ZERO : rangeMin) + "–"
                + stripZero(rangeMax == null ? min : rangeMax) + " 分/" + unitChar(ruleUnit)
                + " = " + stripZero(min) + "–" + stripZero(max) + " 分（需人工在区间内选择）";
        return new Score("PENDING_MANUAL", null, min, max, calculation, List.of());
    }

    /** STEP：数量落入档位整档计分，受单条上限约束；未落入任何档位 → 阻断转人工。 */
    private static Score step(List<StepTier> tiers, BigDecimal maxPoints, BigDecimal quantity, String ruleUnit) {
        if (tiers == null || tiers.isEmpty()) {
            return Score.pendingSupplement("规则未配置阶梯档位，转人工核定", List.of("规则未配置阶梯档位，转人工核定"));
        }
        for (StepTier tier : tiers) {
            if (tier == null || tier.from() == null) {
                continue;
            }
            boolean below = quantity.intValue() >= tier.from()
                    && (tier.to() == null || quantity.intValue() <= tier.to());
            if (below) {
                BigDecimal points = tier.points() == null ? BigDecimal.ZERO : tier.points();
                if (maxPoints != null && points.compareTo(maxPoints) > 0) {
                    points = maxPoints;
                }
                points = points.setScale(2, RoundingMode.HALF_UP);
                String tierText = tier.to() == null
                        ? "第 " + tier.from() + " 次及以上"
                        : "第 " + tier.from() + "–" + tier.to() + " " + unitChar(ruleUnit);
                String capNote = maxPoints != null ? "（单条上限 " + stripZero(maxPoints) + " 分）" : "";
                String calculation = stripZero(quantity) + " " + unitChar(ruleUnit) + "：" + tierText
                        + " 计 " + stripZero(points) + " 分" + capNote;
                return new Score("CALCULATED", points, points, null, calculation, List.of());
            }
        }
        return Score.pendingSupplement("数量不在规则阶梯档位范围内，转人工核定",
                List.of("数量不在阶梯档位范围内，转人工核定"));
    }

    /** 去掉无意义的尾零（2.00 → 2，2.50 保留 2.50），计算式文本更可读。 */
    private static String stripZero(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0);
        }
        return stripped.toPlainString();
    }
}
