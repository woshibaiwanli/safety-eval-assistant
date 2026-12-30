package com.sae.rule.domain;

import com.sae.common.domain.FieldErrorItem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 规则字段校验（纯 Java，无框架依赖）。返回的 {@link FieldErrorItem} 顺序固定，便于测试与前端定位：
 *
 * <ol>
 *   <li>ruleCode（非空、大写字母/数字/-/_ 2–64 位）</li>
 *   <li>title（非空、≤200 字）</li>
 *   <li>level / scoringUnit / calcMode（非空）</li>
 *   <li>ruleText（≤5000 字）/ issueType（≤64 字）/ sourceNote（≤500 字）</li>
 *   <li>按 calcMode 分支：
 *     <ul>
 *       <li>FIXED：unitPoints 必填、≥0、≤999999.99；rangeMin/rangeMax/stepTiers 必须为空</li>
 *       <li>RANGE：rangeMin、rangeMax 必填且 ≥0、≤999999.99，min ≤ max；unitPoints/stepTiers 必须为空</li>
 *       <li>STEP：stepTiers 必填（1–20 档，from ≥ 1 整数，to 为空仅限最后一档，from 升序且后一档 from &gt; 前一档 to，
 *           points ≥ 0）；unitPoints/rangeMin/rangeMax 必须为空</li>
 *     </ul>
 *   </li>
 *   <li>maxPoints（可空；非空时 ≥0、≤999999.99）</li>
 *   <li>effectiveTo（与 effectiveFrom 同时非空时不得早于 effectiveFrom）</li>
 * </ol>
 */
public final class RuleValidator {

    /** 阶梯分档档数上限。 */
    public static final int MAX_TIERS = 20;

    private static final BigDecimal MAX_AMOUNT = new BigDecimal("999999.99");
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,63}$");

    private RuleValidator() {
    }

    public static List<FieldErrorItem> validate(RuleInput input) {
        List<FieldErrorItem> errors = new ArrayList<>();
        if (input == null) {
            errors.add(new FieldErrorItem("ruleCode", null, "规则字段不能为空"));
            return List.copyOf(errors);
        }

        // 1. 规则编码
        String code = input.ruleCode() == null ? "" : input.ruleCode().trim();
        if (code.isEmpty()) {
            errors.add(err("ruleCode", "规则编码不能为空"));
        } else if (!CODE_PATTERN.matcher(code).matches()) {
            errors.add(err("ruleCode", "规则编码只能由大写字母、数字、-、_ 组成（2–64 位，以大写字母或数字开头）"));
        }

        // 2. 规则名称
        String title = input.title() == null ? "" : input.title().trim();
        if (title.isEmpty()) {
            errors.add(err("title", "规则名称不能为空"));
        } else if (title.length() > 200) {
            errors.add(err("title", "规则名称不能超过 200 字"));
        }

        // 3–5. 枚举必填
        if (input.level() == null) {
            errors.add(err("level", "等级不能为空"));
        }
        if (input.scoringUnit() == null) {
            errors.add(err("scoringUnit", "计分单位不能为空"));
        }
        if (input.calcMode() == null) {
            errors.add(err("calcMode", "计算方式不能为空"));
        }

        // 6–8. 文本长度
        if (input.ruleText() != null && input.ruleText().length() > 5000) {
            errors.add(err("ruleText", "规则原文不能超过 5000 字"));
        }
        if (input.issueType() != null && input.issueType().length() > 64) {
            errors.add(err("issueType", "问题类型不能超过 64 字"));
        }
        if (input.sourceNote() != null && input.sourceNote().length() > 500) {
            errors.add(err("sourceNote", "来源说明不能超过 500 字"));
        }

        // 9. 计算方式分支
        CalcMode mode = input.calcMode();
        if (mode == CalcMode.FIXED) {
            if (input.unitPoints() == null) {
                errors.add(err("unitPoints", "FIXED 必须填写单位分值"));
            } else {
                checkAmount(errors, "unitPoints", input.unitPoints(), "单位分值");
            }
            if (input.rangeMin() != null) {
                errors.add(err("rangeMin", "FIXED 不能填写区间下限"));
            }
            if (input.rangeMax() != null) {
                errors.add(err("rangeMax", "FIXED 不能填写区间上限"));
            }
            if (input.stepTiers() != null) {
                errors.add(err("stepTiers", "FIXED 不能填写阶梯分档"));
            }
        } else if (mode == CalcMode.RANGE) {
            if (input.rangeMin() == null) {
                errors.add(err("rangeMin", "RANGE 必须填写区间下限"));
            } else {
                checkAmount(errors, "rangeMin", input.rangeMin(), "区间下限");
            }
            if (input.rangeMax() == null) {
                errors.add(err("rangeMax", "RANGE 必须填写区间上限"));
            } else {
                checkAmount(errors, "rangeMax", input.rangeMax(), "区间上限");
            }
            if (input.rangeMin() != null && input.rangeMax() != null
                    && input.rangeMin().signum() >= 0 && input.rangeMax().signum() >= 0
                    && input.rangeMin().compareTo(input.rangeMax()) > 0) {
                errors.add(err("rangeMax", "区间下限不能大于区间上限"));
            }
            if (input.unitPoints() != null) {
                errors.add(err("unitPoints", "RANGE 不能填写单位分值"));
            }
            if (input.stepTiers() != null) {
                errors.add(err("stepTiers", "RANGE 不能填写阶梯分档"));
            }
        } else if (mode == CalcMode.STEP) {
            if (input.stepTiers() == null || input.stepTiers().isEmpty()) {
                errors.add(err("stepTiers", "STEP 必须填写阶梯分档"));
            } else {
                validateTiers(errors, input.stepTiers());
            }
            if (input.unitPoints() != null) {
                errors.add(err("unitPoints", "STEP 不能填写单位分值"));
            }
            if (input.rangeMin() != null) {
                errors.add(err("rangeMin", "STEP 不能填写区间下限"));
            }
            if (input.rangeMax() != null) {
                errors.add(err("rangeMax", "STEP 不能填写区间上限"));
            }
        }

        // 10. 单条上限
        if (input.maxPoints() != null) {
            checkAmount(errors, "maxPoints", input.maxPoints(), "单条上限");
        }

        // 11. 生效日期区间
        if (input.effectiveFrom() != null && input.effectiveTo() != null
                && input.effectiveFrom().isAfter(input.effectiveTo())) {
            errors.add(err("effectiveTo", "生效截止日期不能早于生效起始日期"));
        }
        return List.copyOf(errors);
    }

    private static void checkAmount(List<FieldErrorItem> errors, String field, BigDecimal value, String label) {
        if (value.signum() < 0) {
            errors.add(err(field, label + "不能为负数"));
        } else if (value.compareTo(MAX_AMOUNT) > 0) {
            errors.add(err(field, label + "不能超过 " + MAX_AMOUNT.toPlainString()));
        }
    }

    private static void validateTiers(List<FieldErrorItem> errors, List<StepTier> tiers) {
        if (tiers.size() > MAX_TIERS) {
            errors.add(err("stepTiers", "阶梯分档最多 " + MAX_TIERS + " 档"));
            return;
        }
        for (int i = 0; i < tiers.size(); i++) {
            StepTier tier = tiers.get(i);
            int no = i + 1;
            if (tier == null) {
                errors.add(err("stepTiers", "第 " + no + " 档不能为空"));
                continue;
            }
            if (tier.from() == null) {
                errors.add(err("stepTiers", "第 " + no + " 档起始值不能为空"));
            } else if (tier.from() < 1) {
                errors.add(err("stepTiers", "第 " + no + " 档起始值必须 ≥ 1"));
            }
            if (tier.points() == null) {
                errors.add(err("stepTiers", "第 " + no + " 档分值不能为空"));
            } else if (tier.points().signum() < 0) {
                errors.add(err("stepTiers", "第 " + no + " 档分值不能为负数"));
            } else if (tier.points().compareTo(MAX_AMOUNT) > 0) {
                errors.add(err("stepTiers", "第 " + no + " 档分值不能超过 " + MAX_AMOUNT.toPlainString()));
            }
            if (tier.from() != null && tier.to() != null && tier.to() < tier.from()) {
                errors.add(err("stepTiers", "第 " + no + " 档结束值不能小于起始值"));
            }
        }
        // 升序、不重叠、仅最后一档可不设上限
        for (int i = 1; i < tiers.size(); i++) {
            StepTier prev = tiers.get(i - 1);
            StepTier cur = tiers.get(i);
            if (prev == null || cur == null) {
                continue;
            }
            if (prev.to() == null) {
                errors.add(err("stepTiers", "只有最后一档允许不设上限（第 " + i + " 档已无上限，不能有后续档位）"));
                continue;
            }
            if (cur.from() != null && cur.from() <= prev.to()) {
                errors.add(err("stepTiers", "第 " + (i + 1) + " 档起始值必须大于上一档结束值（阶梯区间不能重叠，且需按起始值升序）"));
            }
        }
    }

    private static FieldErrorItem err(String field, String reason) {
        return new FieldErrorItem(field, null, reason);
    }
}
