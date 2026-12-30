package com.sae.rule.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.common.domain.FieldErrorItem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** RuleValidator 单测：FIXED/RANGE/STEP 分支、负数、min&gt;max、阶梯重叠/乱序/无上限/from&lt;1、日期区间、编码格式、错误顺序。 */
class RuleValidatorTest {

    /** 可变测试构造器（默认是一条合法的 FIXED 规则）。 */
    private static final class B {
        String ruleCode = "R-FIRE-001";
        String title = "灭火器未按要求检查";
        String ruleText = "每发现 1 具未检查灭火器计 1 分。";
        RuleLevel level = RuleLevel.GENERAL;
        String issueType = "FIRE_EQUIPMENT";
        Long standardVersionId = null;
        Long clauseId = null;
        ScoringUnit scoringUnit = ScoringUnit.PER_ITEM;
        CalcMode calcMode = CalcMode.FIXED;
        BigDecimal unitPoints = new BigDecimal("1.00");
        BigDecimal rangeMin = null;
        BigDecimal rangeMax = null;
        List<StepTier> stepTiers = null;
        BigDecimal maxPoints = new BigDecimal("2.00");
        boolean stackable = false;
        LocalDate effectiveFrom = LocalDate.of(2026, 1, 1);
        LocalDate effectiveTo = LocalDate.of(2026, 12, 31);
        String sourceNote = "示例";

        RuleInput build() {
            return new RuleInput(ruleCode, title, ruleText, level, issueType, standardVersionId, clauseId,
                    scoringUnit, calcMode, unitPoints, rangeMin, rangeMax, stepTiers, maxPoints, stackable,
                    effectiveFrom, effectiveTo, sourceNote);
        }
    }

    private static List<String> fields(List<FieldErrorItem> errors) {
        return errors.stream().map(FieldErrorItem::field).toList();
    }

    private static StepTier tier(int from, Integer to, String points) {
        return new StepTier(from, to, new BigDecimal(points));
    }

    @Test
    void validFixedRulePasses() {
        assertThat(RuleValidator.validate(new B().build())).isEmpty();
    }

    @Test
    void fixedRequiresUnitPointsAndBounds() {
        B b = new B();
        b.unitPoints = null;
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("unitPoints");
        assertThat(errors.get(0).reason()).isEqualTo("FIXED 必须填写单位分值");

        b.unitPoints = new BigDecimal("-0.01");
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("unitPoints");
        assertThat(errors.get(0).reason()).contains("不能为负数");

        b.unitPoints = new BigDecimal("1000000.00");
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("unitPoints");
        assertThat(errors.get(0).reason()).contains("999999.99");

        b.unitPoints = BigDecimal.ZERO;
        assertThat(RuleValidator.validate(b.build())).isEmpty();
    }

    @Test
    void fixedRejectsRangeAndStepFields() {
        B b = new B();
        b.rangeMin = BigDecimal.ONE;
        b.rangeMax = BigDecimal.TWO;
        b.stepTiers = List.of(tier(1, 2, "1"));
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("rangeMin", "rangeMax", "stepTiers");
        assertThat(errors).allSatisfy(e -> assertThat(e.reason()).startsWith("FIXED 不能填写"));
    }

    @Test
    void validRangeRulePasses() {
        B b = new B();
        b.calcMode = CalcMode.RANGE;
        b.unitPoints = null;
        b.rangeMin = BigDecimal.ONE;
        b.rangeMax = BigDecimal.TWO;
        assertThat(RuleValidator.validate(b.build())).isEmpty();

        // min == max 允许
        b.rangeMin = BigDecimal.TWO;
        assertThat(RuleValidator.validate(b.build())).isEmpty();
    }

    @Test
    void rangeRequiresBothBoundsAndOrder() {
        B b = new B();
        b.calcMode = CalcMode.RANGE;
        b.unitPoints = null;
        b.rangeMin = null;
        b.rangeMax = null;
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("rangeMin", "rangeMax");
        assertThat(errors.get(0).reason()).isEqualTo("RANGE 必须填写区间下限");
        assertThat(errors.get(1).reason()).isEqualTo("RANGE 必须填写区间上限");

        b.rangeMin = new BigDecimal("3.00");
        b.rangeMax = new BigDecimal("2.00");
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("rangeMax");
        assertThat(errors.get(0).reason()).isEqualTo("区间下限不能大于区间上限");

        b.rangeMin = new BigDecimal("-1");
        b.rangeMax = new BigDecimal("2");
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("rangeMin");
        assertThat(errors.get(0).reason()).contains("不能为负数");
    }

    @Test
    void rangeRejectsUnitPointsAndStepTiers() {
        B b = new B();
        b.calcMode = CalcMode.RANGE;
        b.unitPoints = new BigDecimal("1.00");
        b.rangeMin = BigDecimal.ONE;
        b.rangeMax = BigDecimal.TWO;
        b.stepTiers = List.of(tier(1, null, "1"));
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("unitPoints", "stepTiers");
        assertThat(errors.get(0).reason()).isEqualTo("RANGE 不能填写单位分值");
        assertThat(errors.get(1).reason()).isEqualTo("RANGE 不能填写阶梯分档");
    }

    @Test
    void validStepRulePasses() {
        B b = new B();
        b.calcMode = CalcMode.STEP;
        b.unitPoints = null;
        b.stepTiers = List.of(tier(1, 2, "2"), tier(3, null, "4"));
        b.maxPoints = new BigDecimal("4.00");
        assertThat(RuleValidator.validate(b.build())).isEmpty();

        // 三档且仅最后一档无上限
        b.stepTiers = List.of(tier(1, 1, "1"), tier(2, 3, "2"), tier(4, null, "3"));
        assertThat(RuleValidator.validate(b.build())).isEmpty();
    }

    @Test
    void stepRequiresTiers() {
        B b = new B();
        b.calcMode = CalcMode.STEP;
        b.unitPoints = null;
        b.stepTiers = null;
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).isEqualTo("STEP 必须填写阶梯分档");

        b.stepTiers = List.of();
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
    }

    @Test
    void stepRejectsOverlapAndUnordered() {
        B b = new B();
        b.calcMode = CalcMode.STEP;
        b.unitPoints = null;

        // 区间重叠：1-3 与 3-5
        b.stepTiers = List.of(tier(1, 3, "1"), tier(3, 5, "2"));
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).contains("第 2 档起始值必须大于上一档结束值");

        // 乱序：3-5 在前、1-2 在后
        b.stepTiers = List.of(tier(3, 5, "2"), tier(1, 2, "1"));
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).contains("升序");

        // 不连续但升序不重叠：允许
        b.stepTiers = List.of(tier(1, 2, "1"), tier(4, 6, "2"), tier(7, null, "3"));
        assertThat(RuleValidator.validate(b.build())).isEmpty();
    }

    @Test
    void stepAllowsOpenEndedOnlyInLastTier() {
        B b = new B();
        b.calcMode = CalcMode.STEP;
        b.unitPoints = null;

        b.stepTiers = List.of(tier(1, null, "1"), tier(3, 5, "2"));
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).contains("只有最后一档允许不设上限");

        b.stepTiers = List.of(tier(1, null, "1"), tier(3, null, "2"));
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).contains("只有最后一档允许不设上限");

        // 单档无上限：允许
        b.stepTiers = List.of(tier(1, null, "1"));
        assertThat(RuleValidator.validate(b.build())).isEmpty();
    }

    @Test
    void stepRejectsBadTierValues() {
        B b = new B();
        b.calcMode = CalcMode.STEP;
        b.unitPoints = null;

        // from < 1
        b.stepTiers = List.of(tier(0, 2, "1"));
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).contains("第 1 档起始值必须 ≥ 1");

        // to < from
        b.stepTiers = List.of(tier(3, 2, "1"));
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).contains("第 1 档结束值不能小于起始值");

        // 负分值
        b.stepTiers = List.of(tier(1, 2, "-1"));
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers");
        assertThat(errors.get(0).reason()).contains("第 1 档分值不能为负数");

        // from / points 缺失
        b.stepTiers = List.of(new StepTier(null, null, null));
        errors = RuleValidator.validate(b.build());
        assertThat(errors).hasSize(2);
        assertThat(errors.get(0).reason()).contains("第 1 档起始值不能为空");
        assertThat(errors.get(1).reason()).contains("第 1 档分值不能为空");
    }

    @Test
    void stepRejectsTooManyTiersAndExtraFields() {
        B b = new B();
        b.calcMode = CalcMode.STEP;
        b.unitPoints = new BigDecimal("1.00");
        b.rangeMin = BigDecimal.ONE;
        b.rangeMax = BigDecimal.TWO;
        List<StepTier> tiers = new ArrayList<>();
        for (int i = 1; i <= RuleValidator.MAX_TIERS + 1; i++) {
            tiers.add(tier(i, i, "1"));
        }
        b.stepTiers = tiers;
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("stepTiers", "unitPoints", "rangeMin", "rangeMax");
        assertThat(errors.get(0).reason()).contains("最多 20 档");
        assertThat(errors.get(1).reason()).isEqualTo("STEP 不能填写单位分值");
        assertThat(errors.get(2).reason()).isEqualTo("STEP 不能填写区间下限");
        assertThat(errors.get(3).reason()).isEqualTo("STEP 不能填写区间上限");
    }

    @Test
    void ruleCodeFormatIsChecked() {
        B ok1 = new B();
        ok1.ruleCode = "R-FIRE_001";
        assertThat(RuleValidator.validate(ok1.build())).isEmpty();
        B ok2 = new B();
        ok2.ruleCode = "R1";
        assertThat(RuleValidator.validate(ok2.build())).isEmpty();

        for (String bad : List.of("", " ", "r-fire-001", "R FIRE", "R-FIRE-001!", "-R-1", "A", "A".repeat(65))) {
            B b = new B();
            b.ruleCode = bad;
            List<FieldErrorItem> errors = RuleValidator.validate(b.build());
            assertThat(fields(errors)).as("ruleCode=%s", bad).containsExactly("ruleCode");
        }
        B blank = new B();
        blank.ruleCode = null;
        assertThat(RuleValidator.validate(blank.build()).get(0).reason()).isEqualTo("规则编码不能为空");
    }

    @Test
    void titleAndTextLengthsAreChecked() {
        B b = new B();
        b.title = " ";
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("title");
        assertThat(errors.get(0).reason()).isEqualTo("规则名称不能为空");

        b.title = "名".repeat(201);
        assertThat(RuleValidator.validate(b.build()).get(0).reason()).isEqualTo("规则名称不能超过 200 字");

        b = new B();
        b.ruleText = "文".repeat(5001);
        b.issueType = "类".repeat(65);
        b.sourceNote = "注".repeat(501);
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("ruleText", "issueType", "sourceNote");
    }

    @Test
    void missingEnumsAreReported() {
        B b = new B();
        b.level = null;
        b.scoringUnit = null;
        b.calcMode = null;
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("level", "scoringUnit", "calcMode");
        assertThat(errors).extracting(FieldErrorItem::reason).containsExactly("等级不能为空", "计分单位不能为空", "计算方式不能为空");
    }

    @Test
    void maxPointsAndEffectiveRangeAreChecked() {
        B b = new B();
        b.maxPoints = new BigDecimal("-1");
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("maxPoints");
        assertThat(errors.get(0).reason()).isEqualTo("单条上限不能为负数");

        b.maxPoints = new BigDecimal("1000000");
        assertThat(RuleValidator.validate(b.build()).get(0).reason()).contains("999999.99");

        b = new B();
        b.maxPoints = null;
        assertThat(RuleValidator.validate(b.build())).isEmpty();

        b = new B();
        b.effectiveFrom = LocalDate.of(2026, 12, 31);
        b.effectiveTo = LocalDate.of(2026, 1, 1);
        errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly("effectiveTo");
        assertThat(errors.get(0).reason()).isEqualTo("生效截止日期不能早于生效起始日期");

        // 只填一端允许
        b.effectiveTo = null;
        assertThat(RuleValidator.validate(b.build())).isEmpty();
    }

    @Test
    void errorOrderIsStable() {
        B b = new B();
        b.ruleCode = "bad code";
        b.title = "";
        b.level = null;
        b.scoringUnit = null;
        b.calcMode = CalcMode.FIXED;
        b.unitPoints = null;
        b.rangeMin = BigDecimal.ONE;
        b.rangeMax = BigDecimal.TWO;
        b.stepTiers = List.of(tier(1, null, "1"));
        b.maxPoints = new BigDecimal("-1");
        b.effectiveFrom = LocalDate.of(2026, 12, 31);
        b.effectiveTo = LocalDate.of(2026, 1, 1);
        List<FieldErrorItem> errors = RuleValidator.validate(b.build());
        assertThat(fields(errors)).containsExactly(
                "ruleCode", "title", "level", "scoringUnit", "unitPoints", "rangeMin", "rangeMax",
                "stepTiers", "maxPoints", "effectiveTo");
    }
}
