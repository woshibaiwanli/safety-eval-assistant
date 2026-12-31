package com.sae.rule.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 规则扣分纯函数单测（m5-spec §B2 要求覆盖：FIXED 上限截断 / RANGE 边界 / STEP 各档 / 数量 0 或负 /
 * 单位不匹配 / 无规则；口径与黄金集 deduction 子集逐条对齐）。
 */
class RuleCalculatorTest {

    private static final BigDecimal ONE = new BigDecimal("1");
    private static final BigDecimal TWO = new BigDecimal("2");

    private RuleCalculator.Score fixed(BigDecimal unitPoints, BigDecimal cap, String qty) {
        return RuleCalculator.compute("FIXED", "PER_ITEM", "PER_ITEM", unitPoints,
                null, null, null, cap, new BigDecimal(qty));
    }

    @Test
    void fixed_恰好等于上限时不截断() {
        RuleCalculator.Score score = fixed(ONE, TWO, "2");
        assertThat(score.pointsState()).isEqualTo("CALCULATED");
        assertThat(score.points()).isEqualByComparingTo("2");
        assertThat(score.calculation()).contains("1 分/具 × 2 具 = 2 分").contains("单条上限 2 分");
    }

    @Test
    void fixed_超出上限时截断到上限() {
        RuleCalculator.Score score = fixed(ONE, TWO, "5");
        assertThat(score.points()).isEqualByComparingTo("2");
        assertThat(score.calculation()).contains("= 2 分（上限截断）");
        // 黄金集 d-002/d-004–d-007：2/3/4/6/10 具 → 一律 2 分
        for (String qty : new String[]{"2", "3", "4", "6", "10"}) {
            assertThat(fixed(ONE, TWO, qty).points()).isEqualByComparingTo("2");
        }
    }

    @Test
    void fixed_无上限时按乘积计() {
        RuleCalculator.Score score = RuleCalculator.compute("FIXED", "PER_ITEM", "PER_ITEM",
                TWO, null, null, null, null, new BigDecimal("3"));
        assertThat(score.points()).isEqualByComparingTo("6");
        assertThat(score.calculation()).doesNotContain("上限");
    }

    @Test
    void range_上下界乘数量且不封顶_黄金集d009到d012() {
        // R-FIRE-002：1–2 分/具；黄金集：1→1–2、2→2–4、3→3–6、4→4–8（单条上限不作用于区间分）
        for (String[] expected : new String[][]{{"1", "1", "2"}, {"2", "2", "4"}, {"3", "3", "6"}, {"4", "4", "8"}}) {
            RuleCalculator.Score score = RuleCalculator.compute("RANGE", "PER_ITEM", "PER_ITEM",
                    null, ONE, TWO, null, TWO, new BigDecimal(expected[0]));
            assertThat(score.pointsState()).as("数量 %s", expected[0]).isEqualTo("PENDING_MANUAL");
            assertThat(score.points()).as("points 必须为 null（人工选择）").isNull();
            assertThat(score.min()).isEqualByComparingTo(expected[1]);
            assertThat(score.max()).isEqualByComparingTo(expected[2]);
            assertThat(score.calculation()).contains("需人工在区间内选择");
        }
    }

    @Test
    void step_各档按档计分_黄金集R_STEP_001() {
        List<StepTier> tiers = List.of(new StepTier(1, 2, TWO), new StepTier(3, null, new BigDecimal("4")));
        // d-015: 0 次 → 0 分；d-016: 1 次 → 2；d-017: 2 次 → 2；d-018: 3 次 → 4；d-019: 5 次 → 4
        for (String[] expected : new String[][]{{"0", "0"}, {"1", "2"}, {"2", "2"}, {"3", "4"}, {"5", "4"}}) {
            RuleCalculator.Score score = RuleCalculator.compute("STEP", "PER_TIME", "PER_TIME",
                    null, null, null, tiers, new BigDecimal("4"), new BigDecimal(expected[0]));
            assertThat(score.pointsState()).isEqualTo("CALCULATED");
            assertThat(score.points()).as("次数 %s", expected[0]).isEqualByComparingTo(expected[1]);
        }
    }

    @Test
    void quantity缺失时阻断为待补充() {
        RuleCalculator.Score score = RuleCalculator.compute("FIXED", "PER_ITEM", "PER_ITEM",
                ONE, null, null, null, TWO, null);
        assertThat(score.pointsState()).isEqualTo("PENDING_SUPPLEMENT");
        assertThat(score.points()).isNull();
        assertThat(score.missing()).containsExactly("数量缺失");
    }

    @Test
    void 数量为0计0分_数量为负阻断() {
        RuleCalculator.Score zero = fixed(ONE, TWO, "0");
        assertThat(zero.pointsState()).isEqualTo("CALCULATED");
        assertThat(zero.points()).isEqualByComparingTo("0");

        RuleCalculator.Score negative = fixed(ONE, TWO, "-1");
        assertThat(negative.pointsState()).isEqualTo("PENDING_SUPPLEMENT");
        assertThat(negative.missing()).isNotEmpty();
    }

    @Test
    void 单位不匹配时阻断并提示规则计分单位() {
        // 黄金集 d-020/d-021：块/台 对按具计的规则 → 阻断
        RuleCalculator.Score mismatch = RuleCalculator.compute("FIXED", "PER_ITEM", "块",
                ONE, null, null, null, TWO, TWO);
        assertThat(mismatch.pointsState()).isEqualTo("PENDING_SUPPLEMENT");
        assertThat(mismatch.missing()).containsExactly("计分单位不匹配：规则按具计");
        // 别名命中：具/每具/PER_ITEM 均匹配
        assertThat(RuleCalculator.unitMatches("具", "PER_ITEM")).isTrue();
        assertThat(RuleCalculator.unitMatches("每具", "PER_ITEM")).isTrue();
        assertThat(RuleCalculator.unitMatches("PER_ITEM", "PER_ITEM")).isTrue();
        assertThat(RuleCalculator.unitMatches("次", "PER_TIME")).isTrue();
        // 窄口径：块/台 不匹配按具计的规则；缺失单位也不匹配
        assertThat(RuleCalculator.unitMatches("块", "PER_ITEM")).isFalse();
        assertThat(RuleCalculator.unitMatches("台", "PER_ITEM")).isFalse();
        assertThat(RuleCalculator.unitMatches(null, "PER_ITEM")).isFalse();
        assertThat(RuleCalculator.unitMatches("", "PER_ITEM")).isFalse();
    }

    @Test
    void 无规则时转人工核定() {
        RuleCalculator.Score score = RuleCalculator.noRule();
        assertThat(score.pointsState()).isEqualTo("PENDING_SUPPLEMENT");
        assertThat(score.points()).isNull();
        assertThat(score.missing()).containsExactly("无匹配规则，转人工核定");
    }
}
