package com.sae.rule.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** RuleFieldDiff 单测：数值按 compareTo、阶梯按内容、日期/ID 输出字符串、字段顺序稳定、CREATE 仅列非空字段。 */
class RuleFieldDiffTest {

    private static RuleInput input(String title, String unitPoints, String maxPoints, List<StepTier> tiers) {
        return new RuleInput("R-X-001", title, "原文", RuleLevel.GENERAL, "FIRE_EQUIPMENT", 10L, 20L,
                ScoringUnit.PER_ITEM, CalcMode.STEP, unitPoints == null ? null : new BigDecimal(unitPoints),
                null, null, tiers, maxPoints == null ? null : new BigDecimal(maxPoints), false,
                LocalDate.of(2026, 1, 1), null, "备注");
    }

    @Test
    void identicalInputsProduceNoChanges() {
        List<StepTier> tiers = List.of(new StepTier(1, 2, new BigDecimal("1")), new StepTier(3, null, new BigDecimal("2")));
        List<StepTier> sameTiers = List.of(new StepTier(1, 2, new BigDecimal("1.00")), new StepTier(3, null, new BigDecimal("2.0")));
        RuleInput a = input("名称", "1.0", "2.00", tiers);
        RuleInput b = input("名称", "1.00", "2", sameTiers);
        assertThat(RuleFieldDiff.diff(a, b)).isEmpty();
        // null 与空列表视为相同
        RuleInput noTiers = input("名称", "1.0", "2.00", null);
        RuleInput emptyTiers = input("名称", "1.0", "2.00", List.of());
        assertThat(RuleFieldDiff.diff(noTiers, emptyTiers)).isEmpty();
    }

    @Test
    void changedFieldsAreReportedInStableOrderWithJsonFriendlyValues() {
        List<StepTier> beforeTiers = List.of(new StepTier(1, 2, new BigDecimal("1")));
        List<StepTier> afterTiers = List.of(new StepTier(1, 2, new BigDecimal("2")), new StepTier(3, null, new BigDecimal("3")));
        RuleInput before = input("旧名称", "1.00", "2.00", beforeTiers);
        RuleInput after = new RuleInput("R-X-001", "新名称", "原文", RuleLevel.SERIOUS, "FIRE_EQUIPMENT", 10L, 21L,
                ScoringUnit.PER_ITEM, CalcMode.STEP, new BigDecimal("1.50"), null, null, afterTiers,
                new BigDecimal("3.00"), true, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 12, 31), "新备注");

        List<RuleFieldDiff.Change> changes = RuleFieldDiff.diff(before, after);
        assertThat(changes).extracting(RuleFieldDiff.Change::field).containsExactly(
                "title", "level", "clauseId", "unitPoints", "stepTiers", "maxPoints", "stackable",
                "effectiveFrom", "effectiveTo", "sourceNote");
        assertThat(changes.get(0).before()).isEqualTo("旧名称");
        assertThat(changes.get(0).after()).isEqualTo("新名称");
        assertThat(changes.get(1).before()).isEqualTo("GENERAL");
        assertThat(changes.get(1).after()).isEqualTo("SERIOUS");
        assertThat(changes.get(2).before()).isEqualTo("20");
        assertThat(changes.get(2).after()).isEqualTo("21");
        assertThat((BigDecimal) changes.get(3).before()).isEqualByComparingTo("1.00");
        assertThat((BigDecimal) changes.get(3).after()).isEqualByComparingTo("1.50");
        assertThat(changes.get(4).after()).isEqualTo(afterTiers);
        assertThat(changes.get(7).before()).isEqualTo("2026-01-01");
        assertThat(changes.get(7).after()).isEqualTo("2026-02-01");
        assertThat(changes.get(8).before()).isNull();
        assertThat(changes.get(8).after()).isEqualTo("2026-12-31");
        assertThat(changes.get(9).before()).isEqualTo("备注");
        assertThat(changes.get(9).after()).isEqualTo("新备注");
    }

    @Test
    void clearingValuesProducesNullAfter() {
        RuleInput before = input("名称", "1.00", "2.00", null);
        RuleInput after = new RuleInput("R-X-001", "名称", "原文", RuleLevel.GENERAL, "FIRE_EQUIPMENT", null, null,
                ScoringUnit.PER_ITEM, CalcMode.FIXED, null, null, null, null, null, false,
                null, null, "");
        List<RuleFieldDiff.Change> changes = RuleFieldDiff.diff(before, after);
        assertThat(changes).extracting(RuleFieldDiff.Change::field).containsExactly(
                "standardVersionId", "clauseId", "calcMode", "unitPoints", "maxPoints", "effectiveFrom", "sourceNote");
        assertThat(changes.get(0).before()).isEqualTo("10");
        assertThat(changes.get(0).after()).isNull();
        assertThat(changes.get(1).after()).isNull();
        assertThat(changes.get(2).before()).isEqualTo("STEP");
        assertThat(changes.get(2).after()).isEqualTo("FIXED");
        assertThat((BigDecimal) changes.get(3).before()).isEqualByComparingTo("1.00");
        assertThat(changes.get(3).after()).isNull();
        assertThat(changes.get(4).after()).isNull();
        assertThat(changes.get(5).after()).isNull();
        // 文本字段清空后为 ""（null 归一为空串）
        assertThat(changes.get(6).before()).isEqualTo("备注");
        assertThat(changes.get(6).after()).isEqualTo("");
    }

    @Test
    void createChangesListOnlyNonDefaultFields() {
        RuleInput fixed = new RuleInput("R-X-002", "名称", "", RuleLevel.GENERAL, "", null, null,
                ScoringUnit.PER_ITEM, CalcMode.FIXED, new BigDecimal("1.00"), null, null, null,
                new BigDecimal("2.00"), false, null, null, "");
        List<RuleFieldDiff.Change> changes = RuleFieldDiff.createChanges(fixed);
        assertThat(changes).extracting(RuleFieldDiff.Change::field).containsExactly(
                "title", "level", "scoringUnit", "calcMode", "unitPoints", "maxPoints");
        assertThat(changes).allSatisfy(c -> assertThat(c.before()).isNull());
        assertThat(changes.get(4).after()).isEqualTo(new BigDecimal("1.00"));
    }
}
