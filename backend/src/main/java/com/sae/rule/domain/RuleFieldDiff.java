package com.sae.rule.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 规则业务字段差异比较（纯函数）：用于导入预览的 changes 与更新审计摘要。
 *
 * <p>比较 17 个业务字段（顺序固定）：title、ruleText、level、issueType、standardVersionId、clauseId、
 * scoringUnit、calcMode、unitPoints、rangeMin、rangeMax、stepTiers、maxPoints、stackable、effectiveFrom、
 * effectiveTo、sourceNote。数值按 compareTo 比较（1.00 与 1 视为相等），阶梯分档按内容比较。</p>
 *
 * <p>输出值均为 JSON 可表示形态：数字 → BigDecimal（number）、日期 → yyyy-MM-dd 字符串、ID → 字符串、
 * 枚举 → 枚举名、stepTiers → StepTier 数组。</p>
 */
public final class RuleFieldDiff {

    /** 单个字段的变化（before/after 为 JSON 可表示值）。 */
    public record Change(String field, Object before, Object after) {
    }

    private RuleFieldDiff() {
    }

    /** 计算 after 相对 before 的变化列表（无变化返回空列表）。 */
    public static List<Change> diff(RuleInput before, RuleInput after) {
        List<Change> changes = new ArrayList<>();
        compareText(changes, "title", before.title(), after.title());
        compareText(changes, "ruleText", before.ruleText(), after.ruleText());
        compare(changes, "level", name(before.level()), name(after.level()));
        compareText(changes, "issueType", before.issueType(), after.issueType());
        compare(changes, "standardVersionId", idText(before.standardVersionId()), idText(after.standardVersionId()));
        compare(changes, "clauseId", idText(before.clauseId()), idText(after.clauseId()));
        compare(changes, "scoringUnit", name(before.scoringUnit()), name(after.scoringUnit()));
        compare(changes, "calcMode", name(before.calcMode()), name(after.calcMode()));
        compareDecimal(changes, "unitPoints", before.unitPoints(), after.unitPoints());
        compareDecimal(changes, "rangeMin", before.rangeMin(), after.rangeMin());
        compareDecimal(changes, "rangeMax", before.rangeMax(), after.rangeMax());
        if (!tiersEqual(before.stepTiers(), after.stepTiers())) {
            changes.add(new Change("stepTiers", before.stepTiers(), after.stepTiers()));
        }
        compareDecimal(changes, "maxPoints", before.maxPoints(), after.maxPoints());
        if (before.stackable() != after.stackable()) {
            changes.add(new Change("stackable", before.stackable(), after.stackable()));
        }
        compare(changes, "effectiveFrom", dateText(before.effectiveFrom()), dateText(after.effectiveFrom()));
        compare(changes, "effectiveTo", dateText(before.effectiveTo()), dateText(after.effectiveTo()));
        compareText(changes, "sourceNote", before.sourceNote(), after.sourceNote());
        return List.copyOf(changes);
    }

    /**
     * 新建规则（CREATE）的变更列表：before 恒为 null，只列出“非空/非默认”的字段（顺序同 {@link #diff}）。
     * 便于导入预览展示将要写入的字段值。
     */
    public static List<Change> createChanges(RuleInput input) {
        List<Change> changes = new ArrayList<>();
        addIfPresent(changes, "title", normalize(input.title()));
        addIfPresent(changes, "ruleText", normalize(input.ruleText()));
        addIfPresent(changes, "level", name(input.level()));
        addIfPresent(changes, "issueType", normalize(input.issueType()));
        addIfPresent(changes, "standardVersionId", idText(input.standardVersionId()));
        addIfPresent(changes, "clauseId", idText(input.clauseId()));
        addIfPresent(changes, "scoringUnit", name(input.scoringUnit()));
        addIfPresent(changes, "calcMode", name(input.calcMode()));
        addIfPresent(changes, "unitPoints", input.unitPoints());
        addIfPresent(changes, "rangeMin", input.rangeMin());
        addIfPresent(changes, "rangeMax", input.rangeMax());
        if (input.stepTiers() != null && !input.stepTiers().isEmpty()) {
            changes.add(new Change("stepTiers", null, input.stepTiers()));
        }
        addIfPresent(changes, "maxPoints", input.maxPoints());
        if (input.stackable()) {
            changes.add(new Change("stackable", null, true));
        }
        addIfPresent(changes, "effectiveFrom", dateText(input.effectiveFrom()));
        addIfPresent(changes, "effectiveTo", dateText(input.effectiveTo()));
        addIfPresent(changes, "sourceNote", normalize(input.sourceNote()));
        return List.copyOf(changes);
    }

    private static void addIfPresent(List<Change> changes, String field, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof String s && s.isEmpty()) {
            return;
        }
        changes.add(new Change(field, null, value));
    }

    private static void compare(List<Change> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            changes.add(new Change(field, before, after));
        }
    }

    private static void compareText(List<Change> changes, String field, String before, String after) {
        compare(changes, field, normalize(before), normalize(after));
    }

    private static void compareDecimal(List<Change> changes, String field, BigDecimal before, BigDecimal after) {
        boolean equal = before == null ? after == null : after != null && before.compareTo(after) == 0;
        if (!equal) {
            changes.add(new Change(field, before, after));
        }
    }

    private static boolean tiersEqual(List<StepTier> a, List<StepTier> b) {
        if (a == null || a.isEmpty()) {
            return b == null || b.isEmpty();
        }
        if (b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            StepTier x = a.get(i);
            StepTier y = b.get(i);
            if (x == null || y == null) {
                if (x != y) {
                    return false;
                }
                continue;
            }
            if (!Objects.equals(x.from(), y.from()) || !Objects.equals(x.to(), y.to())) {
                return false;
            }
            boolean pointsEqual = x.points() == null ? y.points() == null
                    : y.points() != null && x.points().compareTo(y.points()) == 0;
            if (!pointsEqual) {
                return false;
            }
        }
        return true;
    }

    private static String normalize(String value) {
        return value == null ? "" : value;
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static String idText(Long id) {
        return id == null ? null : String.valueOf(id);
    }

    private static String dateText(java.time.LocalDate date) {
        return date == null ? null : date.toString();
    }
}
