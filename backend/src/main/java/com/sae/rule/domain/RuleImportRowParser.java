package com.sae.rule.domain;

import com.sae.common.domain.FieldErrorItem;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 规则 Excel 导入的“表头映射 + 数据行解析”（纯 Java，不依赖 POI；单元格值由 infra 读成 {@link RawCell}）。
 *
 * <p>列映射（中文表头 → 字段）：</p>
 * <pre>
 * 规则编码→ruleCode（必填） 规则名称→title（必填） 等级→level（必填） 计分单位→scoringUnit（必填）
 * 计算方式→calcMode（必填） 规则原文→ruleText 问题类型→issueType 单位分值→unitPoints
 * 区间下限→rangeMin 区间上限→rangeMax 阶梯分档→stepTiers 单条上限→maxPoints 可叠加→stackable
 * 生效起始→effectiveFrom 生效截止→effectiveTo 来源说明→sourceNote
 * </pre>
 *
 * <p>取值规则：枚举接受中文（一般/严重/重大、每具/每处/每项/每次/每人、固定分/区间分/阶梯分）或枚举码（大小写不敏感）；
 * 可叠加接受 是/否、true/false、1/0、yes/no（空=否）；日期接受日期单元格或文本（yyyy-MM-dd、yyyy/M/d、yyyy-M-d）；
 * 阶梯分档接受文本语法（1-2:1;3-:2）或 JSON 数组；空单元格 = null（可叠加 = false）。</p>
 *
 * <p>解析错误与 {@link RuleValidator} 的校验错误合并输出，同一字段不重复报错；错误按模板列顺序稳定排序。</p>
 */
public final class RuleImportRowParser {

    /** 数据行（非空行）上限；超限由读取器抛 RULE_1002。 */
    public static final int MAX_DATA_ROWS = 2000;

    private static final Map<String, String> HEADER_TO_FIELD;
    private static final Map<String, String> FIELD_TO_HEADER;
    private static final Map<String, Integer> FIELD_ORDER;
    private static final List<String> REQUIRED_FIELDS = List.of("ruleCode", "title", "level", "scoringUnit", "calcMode");

    static {
        Map<String, String> h2f = new LinkedHashMap<>();
        h2f.put("规则编码", "ruleCode");
        h2f.put("规则名称", "title");
        h2f.put("等级", "level");
        h2f.put("计分单位", "scoringUnit");
        h2f.put("计算方式", "calcMode");
        h2f.put("规则原文", "ruleText");
        h2f.put("问题类型", "issueType");
        h2f.put("单位分值", "unitPoints");
        h2f.put("区间下限", "rangeMin");
        h2f.put("区间上限", "rangeMax");
        h2f.put("阶梯分档", "stepTiers");
        h2f.put("单条上限", "maxPoints");
        h2f.put("可叠加", "stackable");
        h2f.put("生效起始", "effectiveFrom");
        h2f.put("生效截止", "effectiveTo");
        h2f.put("来源说明", "sourceNote");
        HEADER_TO_FIELD = Collections.unmodifiableMap(h2f);
        Map<String, String> f2h = new LinkedHashMap<>();
        Map<String, Integer> order = new LinkedHashMap<>();
        int i = 0;
        for (Map.Entry<String, String> e : h2f.entrySet()) {
            f2h.put(e.getValue(), e.getKey());
            order.put(e.getValue(), i++);
        }
        FIELD_TO_HEADER = Collections.unmodifiableMap(f2h);
        FIELD_ORDER = Collections.unmodifiableMap(order);
    }

    private RuleImportRowParser() {
    }

    /** 表头映射结果：字段 → 列下标；缺失的必需列（中文列名，按模板顺序）。 */
    public record HeaderMapping(Map<String, Integer> fieldToIndex, List<String> missingRequired) {

        public boolean has(String field) {
            return fieldToIndex.containsKey(field);
        }
    }

    /** 单行错误（rowNo 为 Excel 1 基行号；column 为中文表头名；field 为字段名）。 */
    public record RowError(int rowNo, String column, String field, String message) {
    }

    /** 一行解析结果：ruleCode 原值（用于预览展示，可能为空串）、入参（可能部分为 null，有错时不应使用）、错误列表。 */
    public record ParsedRow(String ruleCode, RuleInput input, List<RowError> errors) {
    }

    /** 解析表头行（第 1 行）：去空白、忽略未知列、重复列取第一个；缺必需列记录到 missingRequired。 */
    public static HeaderMapping parseHeader(List<String> headerCells) {
        Map<String, Integer> fieldToIndex = new LinkedHashMap<>();
        if (headerCells != null) {
            for (int i = 0; i < headerCells.size(); i++) {
                String raw = headerCells.get(i);
                String header = raw == null ? "" : raw.trim();
                String field = HEADER_TO_FIELD.get(header);
                if (field != null && !fieldToIndex.containsKey(field)) {
                    fieldToIndex.put(field, i);
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (String field : REQUIRED_FIELDS) {
            if (!fieldToIndex.containsKey(field)) {
                missing.add(FIELD_TO_HEADER.get(field));
            }
        }
        return new HeaderMapping(Collections.unmodifiableMap(fieldToIndex), List.copyOf(missing));
    }

    /** 解析一行数据（cells 与表头列下标对齐）。 */
    public static ParsedRow parseRow(int rowNo, List<RawCell> cells, HeaderMapping mapping) {
        RowContext ctx = new RowContext(rowNo, cells == null ? List.of() : cells, mapping);

        String ruleCode = ctx.text("ruleCode");
        if (ruleCode.isEmpty()) {
            ctx.error("ruleCode", "规则编码不能为空");
        }
        String title = ctx.text("title");
        String ruleText = ctx.text("ruleText");
        String issueType = ctx.text("issueType");
        String sourceNote = ctx.text("sourceNote");

        RuleLevel level = ctx.enumValue("level", "等级", RuleLevel::fromText,
                "一般/严重/重大 或 GENERAL/SERIOUS/CRITICAL");
        ScoringUnit scoringUnit = ctx.enumValue("scoringUnit", "计分单位", ScoringUnit::fromText,
                "每具/每处/每项/每次/每人 或 PER_ITEM/PER_PLACE/PER_POINT/PER_TIME/PER_PERSON");
        CalcMode calcMode = ctx.enumValue("calcMode", "计算方式", CalcMode::fromText,
                "固定分/区间分/阶梯分 或 FIXED/RANGE/STEP");

        BigDecimal unitPoints = ctx.decimal("unitPoints", "单位分值");
        BigDecimal rangeMin = ctx.decimal("rangeMin", "区间下限");
        BigDecimal rangeMax = ctx.decimal("rangeMax", "区间上限");
        BigDecimal maxPoints = ctx.decimal("maxPoints", "单条上限");
        List<StepTier> stepTiers = ctx.stepTiers();
        boolean stackable = ctx.bool("stackable", "可叠加");
        LocalDate effectiveFrom = ctx.date("effectiveFrom", "生效起始");
        LocalDate effectiveTo = ctx.date("effectiveTo", "生效截止");

        RuleInput input = new RuleInput(ruleCode, title, ruleText, level, issueType, null, null, scoringUnit,
                calcMode, unitPoints, rangeMin, rangeMax, stepTiers, maxPoints, stackable,
                effectiveFrom, effectiveTo, sourceNote);

        for (FieldErrorItem item : RuleValidator.validate(input)) {
            if (!ctx.badFields.contains(item.field())) {
                ctx.addError(item.field(), item.reason());
            }
        }
        ctx.errors.sort(Comparator.comparingInt(e -> FIELD_ORDER.getOrDefault(e.field(), Integer.MAX_VALUE)));
        return new ParsedRow(ruleCode, input, List.copyOf(ctx.errors));
    }

    /** 字段对应的中文列名（未知字段原样返回）。 */
    public static String columnOf(String field) {
        return FIELD_TO_HEADER.getOrDefault(field, field);
    }

    /** 单行解析上下文：按字段取单元格、记录错误。 */
    private static final class RowContext {

        private final int rowNo;
        private final List<RawCell> cells;
        private final HeaderMapping mapping;
        private final List<RowError> errors = new ArrayList<>();
        private final Set<String> badFields = new HashSet<>();

        RowContext(int rowNo, List<RawCell> cells, HeaderMapping mapping) {
            this.rowNo = rowNo;
            this.cells = cells;
            this.mapping = mapping;
        }

        RawCell cell(String field) {
            Integer index = mapping.fieldToIndex().get(field);
            if (index == null || index < 0 || index >= cells.size()) {
                return RawCell.blank();
            }
            RawCell c = cells.get(index);
            return c == null ? RawCell.blank() : c;
        }

        void error(String field, String message) {
            addError(field, message);
            badFields.add(field);
        }

        void addError(String field, String message) {
            errors.add(new RowError(rowNo, columnOf(field), field, message));
        }

        String text(String field) {
            RawCell c = cell(field);
            return switch (c.kind()) {
                case BLANK -> "";
                case TEXT -> c.text() == null ? "" : c.text().trim();
                case NUMBER -> c.number() == null ? "" : c.number().stripTrailingZeros().toPlainString();
                case DATE -> c.date() == null ? "" : c.date().toString();
            };
        }

        <T> T enumValue(String field, String label, Function<String, Optional<T>> parser, String hint) {
            String raw = text(field);
            if (raw.isEmpty()) {
                return null; // 必填缺失由校验器报告
            }
            Optional<T> value = parser.apply(raw);
            if (value.isEmpty()) {
                error(field, label + "取值非法（应为 " + hint + "）：" + raw);
                return null;
            }
            return value.get();
        }

        BigDecimal decimal(String field, String label) {
            RawCell c = cell(field);
            if (c.isBlank()) {
                return null;
            }
            if (c.kind() == RawCell.Kind.NUMBER) {
                return c.number();
            }
            if (c.kind() == RawCell.Kind.TEXT) {
                try {
                    return new BigDecimal(c.text().trim());
                } catch (NumberFormatException ex) {
                    error(field, label + "必须是数字");
                    return null;
                }
            }
            error(field, label + "必须是数字");
            return null;
        }

        boolean bool(String field, String label) {
            RawCell c = cell(field);
            if (c.isBlank()) {
                return false;
            }
            if (c.kind() == RawCell.Kind.NUMBER) {
                BigDecimal n = c.number();
                if (n.compareTo(BigDecimal.ZERO) == 0) {
                    return false;
                }
                if (n.compareTo(BigDecimal.ONE) == 0) {
                    return true;
                }
                error(field, label + "只能填写 是/否");
                return false;
            }
            if (c.kind() == RawCell.Kind.TEXT) {
                String t = c.text().trim().toLowerCase(Locale.ROOT);
                if (t.isEmpty() || t.equals("否") || t.equals("false") || t.equals("0")
                        || t.equals("no") || t.equals("n")) {
                    return false;
                }
                if (t.equals("是") || t.equals("true") || t.equals("1") || t.equals("yes") || t.equals("y")) {
                    return true;
                }
                error(field, label + "只能填写 是/否");
                return false;
            }
            error(field, label + "只能填写 是/否");
            return false;
        }

        LocalDate date(String field, String label) {
            RawCell c = cell(field);
            if (c.isBlank()) {
                return null;
            }
            if (c.kind() == RawCell.Kind.DATE) {
                return c.date();
            }
            if (c.kind() == RawCell.Kind.TEXT) {
                try {
                    return RuleDates.parse(c.text());
                } catch (DateTimeParseException ex) {
                    error(field, label + "必须是日期（yyyy-MM-dd）");
                    return null;
                }
            }
            error(field, label + "必须是日期（yyyy-MM-dd）");
            return null;
        }

        List<StepTier> stepTiers() {
            RawCell c = cell("stepTiers");
            if (c.isBlank()) {
                return null;
            }
            if (c.kind() == RawCell.Kind.TEXT) {
                try {
                    return StepTierParser.parse(c.text());
                } catch (IllegalArgumentException ex) {
                    error("stepTiers", ex.getMessage());
                    return null;
                }
            }
            error("stepTiers", "阶梯分档格式不正确（应为 1-2:1;3-:2 或 JSON 数组）");
            return null;
        }
    }
}
