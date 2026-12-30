package com.sae.rule.app;

import com.sae.common.domain.FieldErrorItem;
import com.sae.rule.domain.CalcMode;
import com.sae.rule.domain.RuleDates;
import com.sae.rule.domain.RuleInput;
import com.sae.rule.domain.RuleLevel;
import com.sae.rule.domain.ScoringUnit;
import com.sae.rule.domain.StepTier;
import com.sae.rule.domain.StepTierParser;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 规则请求体（Map）→ {@link RuleInput} 的类型转换（创建与 PATCH 共用）。
 *
 * <p>PATCH 采用 Map 语义：{@code containsKey} 区分“未传=不改”与“传 null=清空/置空”；类型转换失败收集为
 * {@link FieldErrorItem}（由服务层统一抛 400 SAE-RULE-1001，field 为字段名）。约定：</p>
 * <ul>
 *   <li>字符串字段 trim；null 按“空”处理（title 等必填由 {@link com.sae.rule.domain.RuleValidator} 报错）</li>
 *   <li>数值：JSON number 或数字字符串；空字符串视为 null</li>
 *   <li>枚举：枚举码（大小写不敏感）或中文名</li>
 *   <li>ID（standardVersionId / clauseId）：正整数或数字字符串；空字符串视为 null</li>
 *   <li>stackable：布尔、是/否、true/false、1/0；null 视为 false</li>
 *   <li>日期：yyyy-MM-dd（兼容 yyyy/M/d、yyyy-M-d）；空字符串视为 null</li>
 *   <li>stepTiers：数组 [{from,to,points}] 或文本/JSON 字符串（走 StepTierParser）；null 清空</li>
 *   <li>ruleCode：仅创建时可设；PATCH 时传不同值报“规则编码不可修改”，传相同值/空值忽略</li>
 * </ul>
 */
final class RuleRequestParser {

    /** 解析结果：input 为合并后的完整入参；errors 为类型转换错误（非空时不应再走字段校验）。 */
    record Parsed(RuleInput input, List<FieldErrorItem> errors) {
    }

    private static final RuleInput EMPTY = new RuleInput(null, null, "", null, "", null, null, null, null,
            null, null, null, null, null, false, null, null, "");

    private RuleRequestParser() {
    }

    static Parsed parseCreate(Map<String, Object> body) {
        List<FieldErrorItem> errors = new ArrayList<>();
        Map<String, Object> map = body == null ? Map.of() : body;
        RuleInput input = merge(EMPTY, map, errors, true);
        return new Parsed(input, List.copyOf(errors));
    }

    static Parsed mergePatch(RuleInput base, Map<String, Object> body) {
        List<FieldErrorItem> errors = new ArrayList<>();
        Map<String, Object> map = body == null ? Map.of() : body;
        RuleInput input = merge(base, map, errors, false);
        return new Parsed(input, List.copyOf(errors));
    }

    private static RuleInput merge(RuleInput base, Map<String, Object> body, List<FieldErrorItem> errors,
                                   boolean create) {
        String ruleCode = base.ruleCode();
        if (body.containsKey("ruleCode")) {
            Object raw = body.get("ruleCode");
            String value = raw == null ? null : stringValue(raw, "ruleCode", errors);
            if (create) {
                ruleCode = value == null ? null : value.trim();
            } else if (value != null && !value.isBlank() && !value.trim().equals(base.ruleCode())) {
                errors.add(new FieldErrorItem("ruleCode", raw, "规则编码不可修改"));
            }
        }

        String title = body.containsKey("title")
                ? stringValue(body.get("title"), "title", errors) : base.title();
        String ruleText = body.containsKey("ruleText")
                ? blankIfNull(stringValue(body.get("ruleText"), "ruleText", errors)) : base.ruleText();
        String issueType = body.containsKey("issueType")
                ? blankIfNull(stringValue(body.get("issueType"), "issueType", errors)) : base.issueType();
        String sourceNote = body.containsKey("sourceNote")
                ? blankIfNull(stringValue(body.get("sourceNote"), "sourceNote", errors)) : base.sourceNote();

        RuleLevel level = body.containsKey("level")
                ? enumValue(body.get("level"), "level", "等级", RuleLevel::fromText, errors) : base.level();
        ScoringUnit scoringUnit = body.containsKey("scoringUnit")
                ? enumValue(body.get("scoringUnit"), "scoringUnit", "计分单位", ScoringUnit::fromText, errors)
                : base.scoringUnit();
        CalcMode calcMode = body.containsKey("calcMode")
                ? enumValue(body.get("calcMode"), "calcMode", "计算方式", CalcMode::fromText, errors)
                : base.calcMode();

        Long standardVersionId = body.containsKey("standardVersionId")
                ? idValue(body.get("standardVersionId"), "standardVersionId", "关联标准版本 ID", errors)
                : base.standardVersionId();
        Long clauseId = body.containsKey("clauseId")
                ? idValue(body.get("clauseId"), "clauseId", "关联条款 ID", errors)
                : base.clauseId();

        BigDecimal unitPoints = body.containsKey("unitPoints")
                ? decimalValue(body.get("unitPoints"), "unitPoints", "单位分值", errors) : base.unitPoints();
        BigDecimal rangeMin = body.containsKey("rangeMin")
                ? decimalValue(body.get("rangeMin"), "rangeMin", "区间下限", errors) : base.rangeMin();
        BigDecimal rangeMax = body.containsKey("rangeMax")
                ? decimalValue(body.get("rangeMax"), "rangeMax", "区间上限", errors) : base.rangeMax();
        BigDecimal maxPoints = body.containsKey("maxPoints")
                ? decimalValue(body.get("maxPoints"), "maxPoints", "单条上限", errors) : base.maxPoints();
        List<StepTier> stepTiers = body.containsKey("stepTiers")
                ? tiersValue(body.get("stepTiers"), errors) : base.stepTiers();
        boolean stackable = body.containsKey("stackable")
                ? boolValue(body.get("stackable"), "stackable", "可叠加", errors) : base.stackable();

        LocalDate effectiveFrom = body.containsKey("effectiveFrom")
                ? dateValue(body.get("effectiveFrom"), "effectiveFrom", "生效起始", errors) : base.effectiveFrom();
        LocalDate effectiveTo = body.containsKey("effectiveTo")
                ? dateValue(body.get("effectiveTo"), "effectiveTo", "生效截止", errors) : base.effectiveTo();

        return new RuleInput(ruleCode, title, ruleText, level, issueType, standardVersionId, clauseId, scoringUnit,
                calcMode, unitPoints, rangeMin, rangeMax, stepTiers, maxPoints, stackable,
                effectiveFrom, effectiveTo, sourceNote);
    }

    private static String blankIfNull(String value) {
        return value == null ? "" : value;
    }

    private static String stringValue(Object raw, String field, List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            return s.trim();
        }
        if (raw instanceof Number || raw instanceof Boolean) {
            return String.valueOf(raw);
        }
        errors.add(new FieldErrorItem(field, raw, "类型不正确，应为字符串"));
        return null;
    }

    private static <T> T enumValue(Object raw, String field, String label, Function<String, Optional<T>> parser,
                                   List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String s)) {
            errors.add(new FieldErrorItem(field, raw, label + "类型不正确，应为字符串"));
            return null;
        }
        if (s.isBlank()) {
            return null;
        }
        Optional<T> parsed = parser.apply(s);
        if (parsed.isEmpty()) {
            errors.add(new FieldErrorItem(field, raw, label + "取值非法：" + s.trim()));
            return null;
        }
        return parsed.get();
    }

    private static BigDecimal decimalValue(Object raw, String field, String label, List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof BigDecimal bd) {
            return bd;
        }
        if (raw instanceof Number n) {
            try {
                return new BigDecimal(n.toString());
            } catch (NumberFormatException ex) {
                errors.add(new FieldErrorItem(field, raw, label + "必须是数字"));
                return null;
            }
        }
        if (raw instanceof String s) {
            String text = s.trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException ex) {
                errors.add(new FieldErrorItem(field, raw, label + "必须是数字"));
                return null;
            }
        }
        errors.add(new FieldErrorItem(field, raw, label + "必须是数字"));
        return null;
    }

    private static Long idValue(Object raw, String field, String label, List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        long value;
        if (raw instanceof Number n) {
            if (raw instanceof Double || raw instanceof Float || raw instanceof BigDecimal) {
                try {
                    value = new BigDecimal(n.toString()).longValueExact();
                } catch (ArithmeticException | NumberFormatException ex) {
                    errors.add(new FieldErrorItem(field, raw, label + "必须是整数"));
                    return null;
                }
            } else {
                value = n.longValue();
            }
        } else if (raw instanceof String s) {
            String text = s.trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                value = Long.parseLong(text);
            } catch (NumberFormatException ex) {
                errors.add(new FieldErrorItem(field, raw, label + "必须是整数"));
                return null;
            }
        } else {
            errors.add(new FieldErrorItem(field, raw, label + "必须是整数"));
            return null;
        }
        if (value <= 0) {
            errors.add(new FieldErrorItem(field, raw, label + "必须是正整数"));
            return null;
        }
        return value;
    }

    private static boolean boolValue(Object raw, String field, String label, List<FieldErrorItem> errors) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof Boolean b) {
            return b;
        }
        if (raw instanceof Number n) {
            BigDecimal v = decimalValue(raw, field, label, errors);
            if (v == null) {
                return false;
            }
            if (v.compareTo(BigDecimal.ZERO) == 0) {
                return false;
            }
            if (v.compareTo(BigDecimal.ONE) == 0) {
                return true;
            }
            errors.add(new FieldErrorItem(field, raw, label + "只能填写 是/否"));
            return false;
        }
        if (raw instanceof String s) {
            String text = s.trim().toLowerCase(Locale.ROOT);
            if (text.isEmpty() || text.equals("否") || text.equals("false") || text.equals("0")
                    || text.equals("no") || text.equals("n")) {
                return false;
            }
            if (text.equals("是") || text.equals("true") || text.equals("1") || text.equals("yes")
                    || text.equals("y")) {
                return true;
            }
            errors.add(new FieldErrorItem(field, raw, label + "只能填写 是/否"));
            return false;
        }
        errors.add(new FieldErrorItem(field, raw, label + "只能填写 是/否"));
        return false;
    }

    private static LocalDate dateValue(Object raw, String field, String label, List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String s)) {
            errors.add(new FieldErrorItem(field, raw, label + "日期格式应为 yyyy-MM-dd"));
            return null;
        }
        String text = s.trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return RuleDates.parse(text);
        } catch (DateTimeParseException ex) {
            errors.add(new FieldErrorItem(field, raw, label + "日期格式应为 yyyy-MM-dd"));
            return null;
        }
    }

    private static List<StepTier> tiersValue(Object raw, List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String s) {
            String text = s.trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                return StepTierParser.parse(text);
            } catch (IllegalArgumentException ex) {
                errors.add(new FieldErrorItem("stepTiers", raw, ex.getMessage()));
                return null;
            }
        }
        if (!(raw instanceof List<?> list)) {
            errors.add(new FieldErrorItem("stepTiers", raw, "阶梯分档必须是数组 [{from,to,points}]"));
            return null;
        }
        List<StepTier> tiers = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                errors.add(new FieldErrorItem("stepTiers", item, "阶梯分档元素必须是对象 {from,to,points}"));
                continue;
            }
            Integer from = tierInt(map.get("from"), "起始值", item, errors);
            Integer to = tierInt(map.get("to"), "结束值", item, errors);
            BigDecimal points = tierDecimal(map.get("points"), item, errors);
            tiers.add(new StepTier(from, to, points));
        }
        return List.copyOf(tiers);
    }

    private static Integer tierInt(Object raw, String label, Object item, List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number n) {
            try {
                return new BigDecimal(n.toString()).intValueExact();
            } catch (ArithmeticException | NumberFormatException ex) {
                errors.add(new FieldErrorItem("stepTiers", item, "阶梯" + label + "必须是整数"));
                return null;
            }
        }
        if (raw instanceof String s) {
            String text = s.trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                return Integer.valueOf(text);
            } catch (NumberFormatException ex) {
                errors.add(new FieldErrorItem("stepTiers", item, "阶梯" + label + "必须是整数"));
                return null;
            }
        }
        errors.add(new FieldErrorItem("stepTiers", item, "阶梯" + label + "必须是整数"));
        return null;
    }

    private static BigDecimal tierDecimal(Object raw, Object item, List<FieldErrorItem> errors) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number n) {
            try {
                return new BigDecimal(n.toString());
            } catch (NumberFormatException ex) {
                errors.add(new FieldErrorItem("stepTiers", item, "阶梯分值必须是数字"));
                return null;
            }
        }
        if (raw instanceof String s) {
            String text = s.trim();
            if (text.isEmpty()) {
                return null;
            }
            try {
                return new BigDecimal(text);
            } catch (NumberFormatException ex) {
                errors.add(new FieldErrorItem("stepTiers", item, "阶梯分值必须是数字"));
                return null;
            }
        }
        errors.add(new FieldErrorItem("stepTiers", item, "阶梯分值必须是数字"));
        return null;
    }
}
