package com.sae.rule.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 规则计分口径的中文摘要（纯 Java，供检索候选的“关联规则”展示；与规则引擎计算无关，仅展示用）。
 *
 * <p>格式（契约 §3.1）：</p>
 * <ul>
 *   <li>FIXED：{@code 固定分 X 分/单位，单条上限 Y 分}（无上限省略后半）；</li>
 *   <li>RANGE：{@code 区间分 X–Y 分/单位，单条上限 Z 分}；</li>
 *   <li>STEP：{@code 阶梯分 1–2 次 2 分、3 次及以上 4 分，单条上限 Z 分}。</li>
 * </ul>
 * <p>单位中文：PER_ITEM→项、PER_PLACE→处、PER_POINT→点、PER_TIME→次、PER_PERSON→人；数字去掉多余的 .00。</p>
 */
public final class RuleSummaryFormatter {

    private RuleSummaryFormatter() {
    }

    public static String format(String calcMode, String scoringUnit, BigDecimal unitPoints, BigDecimal rangeMin,
                                BigDecimal rangeMax, List<StepTier> stepTiers, BigDecimal maxPoints) {
        String unit = unitLabel(scoringUnit);
        String body;
        if ("RANGE".equals(calcMode)) {
            body = "区间分 " + num(rangeMin) + "–" + num(rangeMax) + " 分/" + unit;
        } else if ("STEP".equals(calcMode)) {
            body = "阶梯分 " + stepText(stepTiers, unit);
        } else {
            body = "固定分 " + num(unitPoints) + " 分/" + unit;
        }
        if (maxPoints != null) {
            body = body + "，单条上限 " + num(maxPoints) + " 分";
        }
        return body;
    }

    /** 计分单位枚举码 → 中文量词（未知/空按“项”）。 */
    public static String unitLabel(String scoringUnit) {
        if (scoringUnit == null) {
            return "项";
        }
        return switch (scoringUnit) {
            case "PER_PLACE" -> "处";
            case "PER_POINT" -> "点";
            case "PER_TIME" -> "次";
            case "PER_PERSON" -> "人";
            default -> "项";
        };
    }

    /** 阶梯文本：{@code 1–2 次 2 分、3 次及以上 4 分}。 */
    static String stepText(List<StepTier> tiers, String unit) {
        if (tiers == null || tiers.isEmpty()) {
            return "（未配置阶梯）";
        }
        List<String> parts = new ArrayList<>();
        for (StepTier tier : tiers) {
            if (tier == null) {
                continue;
            }
            String from = tier.from() == null ? "0" : String.valueOf(tier.from());
            String points = num(tier.points());
            if (tier.to() == null) {
                parts.add(from + " " + unit + "及以上 " + points + " 分");
            } else if (tier.to().equals(tier.from())) {
                parts.add(from + " " + unit + " " + points + " 分");
            } else {
                parts.add(from + "–" + tier.to() + " " + unit + " " + points + " 分");
            }
        }
        return parts.isEmpty() ? "（未配置阶梯）" : String.join("、", parts);
    }

    /** 数字去尾零（1.00 → 1，1.50 → 1.5，10.00 → 10）；null 按 0。 */
    public static String num(BigDecimal value) {
        if (value == null) {
            return "0";
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.toPlainString();
    }
}
