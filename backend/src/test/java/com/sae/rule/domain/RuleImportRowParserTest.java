package com.sae.rule.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** RuleImportRowParser 单测：表头映射、中文枚举/布尔/日期/数字/阶梯映射、校验错误落到中文列名与稳定顺序。 */
class RuleImportRowParserTest {

    private static final List<String> FULL_HEADERS = List.of(
            "规则编码", "规则名称", "等级", "计分单位", "计算方式", "规则原文", "问题类型", "单位分值",
            "区间下限", "区间上限", "阶梯分档", "单条上限", "可叠加", "生效起始", "生效截止", "来源说明");

    private static final Map<String, String> FIELD_BY_HEADER = new LinkedHashMap<>();

    static {
        FIELD_BY_HEADER.put("规则编码", "ruleCode");
        FIELD_BY_HEADER.put("规则名称", "title");
        FIELD_BY_HEADER.put("等级", "level");
        FIELD_BY_HEADER.put("计分单位", "scoringUnit");
        FIELD_BY_HEADER.put("计算方式", "calcMode");
        FIELD_BY_HEADER.put("规则原文", "ruleText");
        FIELD_BY_HEADER.put("问题类型", "issueType");
        FIELD_BY_HEADER.put("单位分值", "unitPoints");
        FIELD_BY_HEADER.put("区间下限", "rangeMin");
        FIELD_BY_HEADER.put("区间上限", "rangeMax");
        FIELD_BY_HEADER.put("阶梯分档", "stepTiers");
        FIELD_BY_HEADER.put("单条上限", "maxPoints");
        FIELD_BY_HEADER.put("可叠加", "stackable");
        FIELD_BY_HEADER.put("生效起始", "effectiveFrom");
        FIELD_BY_HEADER.put("生效截止", "effectiveTo");
        FIELD_BY_HEADER.put("来源说明", "sourceNote");
    }

    /** 按给定表头顺序，用“列名 → 单元格”构造一行单元格。 */
    private static List<RawCell> cells(List<String> headers, Map<String, RawCell> byHeader) {
        List<RawCell> cells = new ArrayList<>();
        for (String header : headers) {
            cells.add(byHeader.getOrDefault(header, RawCell.blank()));
        }
        return cells;
    }

    private static Map<String, RawCell> textRow() {
        Map<String, RawCell> row = new LinkedHashMap<>();
        row.put("规则编码", RawCell.text(" R-FIRE-001 "));
        row.put("规则名称", RawCell.text(" 灭火器未按要求检查 "));
        row.put("等级", RawCell.text("一般"));
        row.put("计分单位", RawCell.text("每具"));
        row.put("计算方式", RawCell.text("固定分"));
        row.put("规则原文", RawCell.text(" 每发现 1 具计 1 分。 "));
        row.put("问题类型", RawCell.text(" FIRE_EQUIPMENT "));
        row.put("单位分值", RawCell.number(new BigDecimal("1")));
        row.put("单条上限", RawCell.text("2.5"));
        row.put("可叠加", RawCell.text("否"));
        row.put("生效起始", RawCell.date(LocalDate.of(2026, 1, 1)));
        row.put("生效截止", RawCell.text("2026/12/31"));
        row.put("来源说明", RawCell.text(" 示例 "));
        return row;
    }

    @Test
    void headerMappingDetectsRequiredColumnsAndIgnoresUnknown() {
        List<String> headers = List.of(" 规则编码 ", "备注", "规则名称", "等级", "计分单位", "计算方式", "规则名称");
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        assertThat(mapping.missingRequired()).isEmpty();
        assertThat(mapping.fieldToIndex().get("ruleCode")).isEqualTo(0);
        assertThat(mapping.fieldToIndex().get("title")).isEqualTo(2); // 重复列取第一个
        assertThat(mapping.has("unitPoints")).isFalse();

        RuleImportRowParser.HeaderMapping missing = RuleImportRowParser.parseHeader(List.of("规则名称", "规则编码"));
        assertThat(missing.missingRequired()).containsExactly("等级", "计分单位", "计算方式");

        RuleImportRowParser.HeaderMapping empty = RuleImportRowParser.parseHeader(List.of());
        assertThat(empty.missingRequired()).containsExactly("规则编码", "规则名称", "等级", "计分单位", "计算方式");
    }

    @Test
    void parsesChineseValuesNumbersDatesAndBoolean() {
        List<String> headers = FULL_HEADERS;
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(2, cells(headers, textRow()), mapping);
        assertThat(parsed.errors()).isEmpty();
        assertThat(parsed.ruleCode()).isEqualTo("R-FIRE-001");
        RuleInput in = parsed.input();
        assertThat(in.ruleCode()).isEqualTo("R-FIRE-001");
        assertThat(in.title()).isEqualTo("灭火器未按要求检查");
        assertThat(in.ruleText()).isEqualTo("每发现 1 具计 1 分。");
        assertThat(in.issueType()).isEqualTo("FIRE_EQUIPMENT");
        assertThat(in.sourceNote()).isEqualTo("示例");
        assertThat(in.level()).isEqualTo(RuleLevel.GENERAL);
        assertThat(in.scoringUnit()).isEqualTo(ScoringUnit.PER_ITEM);
        assertThat(in.calcMode()).isEqualTo(CalcMode.FIXED);
        assertThat(in.unitPoints()).isEqualByComparingTo("1");
        assertThat(in.maxPoints()).isEqualByComparingTo("2.5");
        assertThat(in.rangeMin()).isNull();
        assertThat(in.rangeMax()).isNull();
        assertThat(in.stepTiers()).isNull();
        assertThat(in.stackable()).isFalse();
        assertThat(in.effectiveFrom()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(in.effectiveTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(in.standardVersionId()).isNull();
        assertThat(in.clauseId()).isNull();
    }

    @Test
    void parsesEnumCodesCaseInsensitivelyAndColumnOrderDoesNotMatter() {
        List<String> headers = List.of("计算方式", "计分单位", "等级", "规则名称", "规则编码", "阶梯分档", "可叠加", "生效起始");
        Map<String, RawCell> row = new LinkedHashMap<>();
        row.put("规则编码", RawCell.text("r-step-001"));
        row.put("规则名称", RawCell.text("重复问题"));
        row.put("等级", RawCell.text("serious"));
        row.put("计分单位", RawCell.text("Per_Time"));
        row.put("计算方式", RawCell.text("step"));
        row.put("阶梯分档", RawCell.text("1-2:2;3-:4"));
        row.put("可叠加", RawCell.text("是"));
        row.put("生效起始", RawCell.text("2026-03-01"));
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(5, cells(headers, row), mapping);

        // 小写 ruleCode 不合法 → 校验器报错在“规则编码”列
        assertThat(parsed.errors()).hasSize(1);
        assertThat(parsed.errors().get(0).rowNo()).isEqualTo(5);
        assertThat(parsed.errors().get(0).column()).isEqualTo("规则编码");
        assertThat(parsed.errors().get(0).field()).isEqualTo("ruleCode");
        RuleInput in = parsed.input();
        assertThat(in.level()).isEqualTo(RuleLevel.SERIOUS);
        assertThat(in.scoringUnit()).isEqualTo(ScoringUnit.PER_TIME);
        assertThat(in.calcMode()).isEqualTo(CalcMode.STEP);
        assertThat(in.stepTiers()).hasSize(2);
        assertThat(in.stepTiers().get(1).to()).isNull();
        assertThat(in.stepTiers().get(1).points()).isEqualByComparingTo("4");
        assertThat(in.stackable()).isTrue();
        assertThat(in.effectiveFrom()).isEqualTo(LocalDate.of(2026, 3, 1));
    }

    @Test
    void parsesJsonStepTiersAndRangeValues() {
        List<String> headers = List.of("规则编码", "规则名称", "等级", "计分单位", "计算方式", "区间下限", "区间上限", "阶梯分档");
        Map<String, RawCell> row = new LinkedHashMap<>();
        row.put("规则编码", RawCell.text("R-STEP-002"));
        row.put("规则名称", RawCell.text("阶梯 JSON"));
        row.put("等级", RawCell.text("重大"));
        row.put("计分单位", RawCell.text("每次"));
        row.put("计算方式", RawCell.text("阶梯分"));
        row.put("阶梯分档", RawCell.text("[{\"from\":1,\"to\":2,\"points\":2},{\"from\":3,\"to\":null,\"points\":4}]"));
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(2, cells(headers, row), mapping);
        assertThat(parsed.errors()).isEmpty();
        assertThat(parsed.input().stepTiers()).hasSize(2);
        assertThat(parsed.input().level()).isEqualTo(RuleLevel.CRITICAL);
    }

    @Test
    void booleanVariantsAreAccepted() {
        List<String> headers = List.of("规则编码", "规则名称", "等级", "计分单位", "计算方式", "单位分值", "可叠加");
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        for (String yes : List.of("是", "true", "TRUE", "1", "yes", "Y")) {
            Map<String, RawCell> row = baseFixedRow();
            row.put("可叠加", RawCell.text(yes));
            RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(2, cells(headers, row), mapping);
            assertThat(parsed.errors()).as("可叠加=%s", yes).isEmpty();
            assertThat(parsed.input().stackable()).isTrue();
        }
        for (String no : List.of("否", "false", "0", "no", "N", "")) {
            Map<String, RawCell> row = baseFixedRow();
            row.put("可叠加", RawCell.text(no));
            RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(2, cells(headers, row), mapping);
            assertThat(parsed.errors()).as("可叠加=%s", no).isEmpty();
            assertThat(parsed.input().stackable()).isFalse();
        }
        Map<String, RawCell> numeric = baseFixedRow();
        numeric.put("可叠加", RawCell.number(BigDecimal.ONE));
        assertThat(RuleImportRowParser.parseRow(2, cells(headers, numeric), mapping).input().stackable()).isTrue();
    }

    private static Map<String, RawCell> baseFixedRow() {
        Map<String, RawCell> row = new LinkedHashMap<>();
        row.put("规则编码", RawCell.text("R-FIX-001"));
        row.put("规则名称", RawCell.text("固定分规则"));
        row.put("等级", RawCell.text("一般"));
        row.put("计分单位", RawCell.text("每具"));
        row.put("计算方式", RawCell.text("固定分"));
        row.put("单位分值", RawCell.text("1"));
        return row;
    }

    @Test
    void parseErrorsUseChineseColumnsAndDeduplicateValidatorErrors() {
        List<String> headers = FULL_HEADERS;
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        Map<String, RawCell> row = textRow();
        row.put("规则编码", RawCell.text(""));
        row.put("等级", RawCell.text("超级严重"));
        row.put("单位分值", RawCell.text("abc"));
        row.put("单条上限", RawCell.text("1.5"));
        row.put("生效起始", RawCell.text("2026-13-40"));
        row.put("可叠加", RawCell.text("可能"));
        row.put("区间下限", RawCell.text("0.5")); // FIXED 不允许
        RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(3, cells(headers, row), mapping);

        List<String> columns = parsed.errors().stream().map(RuleImportRowParser.RowError::column).toList();
        assertThat(columns).containsExactly("规则编码", "等级", "单位分值", "区间下限", "可叠加", "生效起始");
        assertThat(parsed.errors()).allSatisfy(e -> assertThat(e.rowNo()).isEqualTo(3));
        Map<String, String> byField = new LinkedHashMap<>();
        parsed.errors().forEach(e -> byField.put(e.field(), e.message()));
        assertThat(byField.get("ruleCode")).isEqualTo("规则编码不能为空");
        assertThat(byField.get("level")).contains("等级取值非法");
        assertThat(byField.get("unitPoints")).isEqualTo("单位分值必须是数字");
        assertThat(byField.get("rangeMin")).isEqualTo("FIXED 不能填写区间下限");
        assertThat(byField.get("stackable")).isEqualTo("可叠加只能填写 是/否");
        assertThat(byField.get("effectiveFrom")).isEqualTo("生效起始必须是日期（yyyy-MM-dd）");
    }

    @Test
    void missingRequiredFieldsReportValidatorMessages() {
        List<String> headers = FULL_HEADERS;
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        Map<String, RawCell> row = new LinkedHashMap<>();
        row.put("规则编码", RawCell.text("R-EMPTY-001"));
        RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(2, cells(headers, row), mapping);
        List<String> messages = parsed.errors().stream().map(RuleImportRowParser.RowError::message).toList();
        assertThat(messages).containsExactly(
                "规则名称不能为空", "等级不能为空", "计分单位不能为空", "计算方式不能为空");
        assertThat(parsed.errors().stream().map(RuleImportRowParser.RowError::column).toList())
                .containsExactly("规则名称", "等级", "计分单位", "计算方式");
    }

    @Test
    void invalidStepTiersAndDateCellsAreReported() {
        List<String> headers = List.of("规则编码", "规则名称", "等级", "计分单位", "计算方式", "阶梯分档", "生效截止", "单条上限");
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        Map<String, RawCell> row = new LinkedHashMap<>();
        row.put("规则编码", RawCell.text("R-STEP-003"));
        row.put("规则名称", RawCell.text("阶梯错误"));
        row.put("等级", RawCell.text("严重"));
        row.put("计分单位", RawCell.text("每次"));
        row.put("计算方式", RawCell.text("阶梯分"));
        row.put("阶梯分档", RawCell.text("1-3:2;2-4:4"));
        row.put("生效截止", RawCell.number(new BigDecimal("46000")));
        row.put("单条上限", RawCell.date(LocalDate.of(2026, 1, 1)));
        RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(4, cells(headers, row), mapping);
        List<String> messages = parsed.errors().stream().map(RuleImportRowParser.RowError::message).toList();
        assertThat(messages).containsExactly(
                "第 2 档起始值必须大于上一档结束值（阶梯区间不能重叠，且需按起始值升序）",
                "单条上限必须是数字",
                "生效截止必须是日期（yyyy-MM-dd）");
    }

    @Test
    void emptyRowCellsYieldRequiredFieldErrorsOnly() {
        List<String> headers = FULL_HEADERS;
        RuleImportRowParser.HeaderMapping mapping = RuleImportRowParser.parseHeader(headers);
        List<RawCell> blanks = new ArrayList<>();
        for (int i = 0; i < headers.size(); i++) {
            blanks.add(RawCell.blank());
        }
        RuleImportRowParser.ParsedRow parsed = RuleImportRowParser.parseRow(2, blanks, mapping);
        assertThat(parsed.ruleCode()).isEmpty();
        assertThat(parsed.errors().stream().map(RuleImportRowParser.RowError::field).toList())
                .containsExactly("ruleCode", "title", "level", "scoringUnit", "calcMode");
    }
}
