package com.sae.rule.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 规则计分口径中文摘要（关联规则展示用）纯单测。 */
class RuleSummaryFormatterTest {

    @Test
    void fixedModeWithAndWithoutMax() {
        assertThat(RuleSummaryFormatter.format("FIXED", "PER_ITEM", new BigDecimal("1.00"), null, null, null,
                new BigDecimal("2.00"))).isEqualTo("固定分 1 分/项，单条上限 2 分");
        assertThat(RuleSummaryFormatter.format("FIXED", "PER_PLACE", new BigDecimal("0.50"), null, null, null, null))
                .isEqualTo("固定分 0.5 分/处");
        assertThat(RuleSummaryFormatter.format("FIXED", "PER_ITEM", new BigDecimal("10.00"), null, null, null, null))
                .isEqualTo("固定分 10 分/项");
    }

    @Test
    void rangeModeUsesEnDashAndOptionalMax() {
        assertThat(RuleSummaryFormatter.format("RANGE", "PER_ITEM", null, new BigDecimal("1.00"),
                new BigDecimal("2.00"), null, new BigDecimal("2.00"))).isEqualTo("区间分 1–2 分/项，单条上限 2 分");
        assertThat(RuleSummaryFormatter.format("RANGE", "PER_POINT", null, new BigDecimal("1.50"),
                new BigDecimal("3.00"), null, null)).isEqualTo("区间分 1.5–3 分/点");
    }

    @Test
    void stepModeFormatsTiersWithOpenEndedLastTier() {
        List<StepTier> tiers = List.of(
                new StepTier(1, 2, new BigDecimal("2.00")),
                new StepTier(3, null, new BigDecimal("4.00")));
        assertThat(RuleSummaryFormatter.format("STEP", "PER_TIME", null, null, null, tiers, new BigDecimal("4.00")))
                .isEqualTo("阶梯分 1–2 次 2 分、3 次及以上 4 分，单条上限 4 分");
        assertThat(RuleSummaryFormatter.format("STEP", "PER_PERSON", null, null, null,
                List.of(new StepTier(1, 1, new BigDecimal("1.5"))), null))
                .isEqualTo("阶梯分 1 人 1.5 分");
        assertThat(RuleSummaryFormatter.format("STEP", "PER_TIME", null, null, null, List.of(), null))
                .isEqualTo("阶梯分 （未配置阶梯）");
    }

    @Test
    void unitLabelsAndNumberFormatting() {
        assertThat(RuleSummaryFormatter.unitLabel("PER_ITEM")).isEqualTo("项");
        assertThat(RuleSummaryFormatter.unitLabel("PER_PLACE")).isEqualTo("处");
        assertThat(RuleSummaryFormatter.unitLabel("PER_POINT")).isEqualTo("点");
        assertThat(RuleSummaryFormatter.unitLabel("PER_TIME")).isEqualTo("次");
        assertThat(RuleSummaryFormatter.unitLabel("PER_PERSON")).isEqualTo("人");
        assertThat(RuleSummaryFormatter.unitLabel(null)).isEqualTo("项");
        assertThat(RuleSummaryFormatter.unitLabel("UNKNOWN")).isEqualTo("项");
        assertThat(RuleSummaryFormatter.num(new BigDecimal("1.00"))).isEqualTo("1");
        assertThat(RuleSummaryFormatter.num(new BigDecimal("1.50"))).isEqualTo("1.5");
        assertThat(RuleSummaryFormatter.num(new BigDecimal("0.00"))).isEqualTo("0");
        assertThat(RuleSummaryFormatter.num(null)).isEqualTo("0");
    }
}
