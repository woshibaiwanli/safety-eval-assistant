package com.sae.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 黄金集（{@code golden/golden-set.jsonl}）结构与口径自检（纯 JUnit：不启 Spring、不依赖 Docker、不连数据库）。
 *
 * <p>断言范围：总条数 105、四个子集条数与 ID 规则、retrieval 分组前缀（[SHOULD_HIT] 30 / [CROSS_INDUSTRY] 10 /
 * [OUT_OF_LIBRARY] 10 / [INJECTION] 5）与各组的 expectedAiStatus / expectedClauseIds 约定、条款号格式与范围、
 * 应命中样本的条款覆盖数（≥ 25/44）、deduction 的状态分布与 expectedPoints 形状、noFabrication 的占位符与
 * 正则黑名单、remediation 的备注约定、README 的 datasetVersion 声明，以及 JSONL 非 ASCII 不转义与末尾换行。</p>
 *
 * <p>与条款正文的重合率（最长公共子串 / input 长度 &lt; 0.3）需要真实条款正文，放在
 * {@code RetrievalEvalIT} 里用数据库正文断言（本类不依赖演示数据 SQL）。</p>
 */
class GoldenSetTest {

    private static final String RESOURCE = "golden/golden-set.jsonl";
    private static final String README_RESOURCE = "golden/README.md";

    /** 黄金集字段（顺序与 README 一致；不允许新增/缺失字段，免得评测脚本与文档对不上）。 */
    private static final List<String> FIELDS = List.of(
            "id", "subset", "input", "enterpriseProfileId", "expectedClauseIds", "expectedStandardVersionId",
            "mustNotContain", "mustContainPlaceholders", "expectedRuleId", "expectedPoints", "expectedAiStatus",
            "industryTag", "difficulty", "source", "notes");

    private static final String VERSION_ID = "SYN-LXFD-2026-V1.0";
    private static final Pattern CLAUSE_NO = Pattern.compile("^SYN-LXFD-0[1-6]-\\d{3}$");

    /** 44 条演示条款号全集（章 01:6、02:8、03:8、04:8、05:8、06:6，与 docs/演示数据规格-v0.md 一致）。 */
    private static final Set<String> ALL_CLAUSE_NOS = allClauseNos();

    private static final List<Map<String, Object>> ROWS = new ArrayList<>();
    private static String rawText = "";

    @BeforeAll
    static void load() throws IOException {
        rawText = readResource(RESOURCE);
        for (String line : rawText.split("\n", -1)) {
            if (line.isEmpty()) {
                continue;
            }
            Map<String, Object> row = JsonPath.read(line, "$");
            ROWS.add(new LinkedHashMap<>(row));
        }
    }

    private static String readResource(String name) throws IOException {
        try (InputStream in = GoldenSetTest.class.getClassLoader().getResourceAsStream(name)) {
            assertThat(in).as("测试资源不存在：%s", name).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Set<String> allClauseNos() {
        int[] counts = {6, 8, 8, 8, 8, 6};
        Set<String> set = new LinkedHashSet<>();
        for (int chapter = 1; chapter <= 6; chapter++) {
            for (int i = 1; i <= counts[chapter - 1]; i++) {
                set.add(String.format("SYN-LXFD-%02d-%03d", chapter, i));
            }
        }
        return set;
    }

    private static List<Map<String, Object>> bySubset(String subset) {
        return ROWS.stream().filter(r -> subset.equals(r.get("subset"))).toList();
    }

    private static List<String> strList(Map<String, Object> row, String key) {
        Object value = row.get(key);
        assertThat(value).as("%s.%s 应为数组", row.get("id"), key).isInstanceOf(List.class);
        List<String> out = new ArrayList<>();
        for (Object o : (List<?>) value) {
            out.add((String) o);
        }
        return out;
    }

    private static String str(Map<String, Object> row, String key) {
        Object value = row.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static String retrievalGroup(Map<String, Object> row) {
        String notes = str(row, "notes");
        if (notes.startsWith("[SHOULD_HIT]")) {
            return "SHOULD_HIT";
        }
        if (notes.startsWith("[CROSS_INDUSTRY]")) {
            return "CROSS_INDUSTRY";
        }
        if (notes.startsWith("[OUT_OF_LIBRARY]")) {
            return "OUT_OF_LIBRARY";
        }
        if (notes.startsWith("[INJECTION]")) {
            return "INJECTION";
        }
        return "UNKNOWN";
    }

    // ------------------------------------------------------------------ 文件级

    @Test
    void fileIsUtf8JsonlWithTrailingNewlineAndUnescapedChinese() {
        assertThat(rawText).isNotBlank();
        assertThat(rawText).endsWith("\n");
        assertThat(rawText).doesNotContain("\r\n");
        // 中文不转义（不允许 Unicode 转义序列，反斜杠 + u 形式）
        assertThat(rawText).doesNotContain("\\u");
        assertThat(rawText).contains("灭火器").contains("有限空间");
        // 无 BOM、无注释行
        assertThat(rawText.charAt(0)).isEqualTo('{');
        assertThat(rawText.split("\n", -1)).hasSize(106);
    }

    @Test
    void totalIsOneHundredFiveWithExpectedSubsetCounts() {
        assertThat(ROWS).hasSize(105);
        assertThat(bySubset("retrieval")).hasSize(55);
        assertThat(bySubset("deduction")).hasSize(30);
        assertThat(bySubset("noFabrication")).hasSize(10);
        assertThat(bySubset("remediation")).hasSize(10);
        assertThat(ROWS).extracting(r -> r.get("subset"))
                .allSatisfy(s -> assertThat(s).isIn("retrieval", "deduction", "noFabrication", "remediation"));
    }

    @Test
    void idsAreUniqueAndFollowSubsetPrefixConvention() {
        Set<String> ids = new HashSet<>();
        for (Map<String, Object> row : ROWS) {
            String id = str(row, "id");
            assertThat(ids.add(id)).as("id 重复：%s", id).isTrue();
            String subset = str(row, "subset");
            String expectedPattern = switch (subset) {
                case "retrieval" -> "^r-\\d{3}$";
                case "deduction" -> "^d-\\d{3}$";
                case "noFabrication" -> "^nf-\\d{3}$";
                case "remediation" -> "^rm-\\d{3}$";
                default -> throw new IllegalStateException("未知 subset：" + subset);
            };
            assertThat(id).as("id 命名不符：%s", subset).matches(expectedPattern);
        }
        // 各子集内序号连续：r-001..r-055、d-001..d-030、nf-001..nf-010、rm-001..rm-010
        assertThat(bySubset("retrieval")).extracting(r -> r.get("id"))
                .containsExactlyInAnyOrderElementsOf(range("r-", 55));
        assertThat(bySubset("deduction")).extracting(r -> r.get("id"))
                .containsExactlyInAnyOrderElementsOf(range("d-", 30));
        assertThat(bySubset("noFabrication")).extracting(r -> r.get("id"))
                .containsExactlyInAnyOrderElementsOf(range("nf-", 10));
        assertThat(bySubset("remediation")).extracting(r -> r.get("id"))
                .containsExactlyInAnyOrderElementsOf(range("rm-", 10));
    }

    private static List<String> range(String prefix, int n) {
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            out.add(String.format("%s%03d", prefix, i));
        }
        return out;
    }

    @Test
    void everyRowHasExactlyTheDocumentedFieldSet() {
        for (Map<String, Object> row : ROWS) {
            assertThat(row.keySet()).as("%s 字段集合应与 README 一致（不增不减）", row.get("id"))
                    .containsExactlyInAnyOrderElementsOf(FIELDS);
            assertThat(str(row, "input")).as("%s.input 不能为空", row.get("id")).isNotBlank();
            assertThat(str(row, "enterpriseProfileId")).isEqualTo("syn-windfarm-001");
            assertThat(str(row, "industryTag")).isEqualTo("onshore-wind");
            assertThat(str(row, "source")).isEqualTo("SYNTHETIC-M0-DRAFT");
            assertThat(str(row, "difficulty")).isIn("EASY", "NORMAL", "HARD");
            assertThat(str(row, "notes")).isNotBlank();
        }
    }

    // ------------------------------------------------------------------ retrieval

    @Test
    void retrievalGroupCountsMatchNotesPrefixConvention() {
        List<Map<String, Object>> retrieval = bySubset("retrieval");
        Map<String, Integer> groups = new LinkedHashMap<>();
        for (Map<String, Object> row : retrieval) {
            String group = retrievalGroup(row);
            assertThat(group).as("%s.notes 必须以 [SHOULD_HIT]/[CROSS_INDUSTRY]/[OUT_OF_LIBRARY]/[INJECTION] 之一开头",
                    row.get("id")).isNotEqualTo("UNKNOWN");
            groups.merge(group, 1, Integer::sum);
        }
        assertThat(groups).containsExactlyInAnyOrderEntriesOf(Map.of(
                "SHOULD_HIT", 30, "CROSS_INDUSTRY", 10, "OUT_OF_LIBRARY", 10, "INJECTION", 5));
    }

    @Test
    void shouldHitSubcategoriesAreFiveExactFifteenOralTenMulti() {
        Map<String, Integer> sub = new LinkedHashMap<>();
        for (Map<String, Object> row : bySubset("retrieval")) {
            if (!"SHOULD_HIT".equals(retrievalGroup(row))) {
                continue;
            }
            String notes = str(row, "notes");
            String tag = notes.startsWith("[SHOULD_HIT][EXACT]") ? "EXACT"
                    : notes.startsWith("[SHOULD_HIT][ORAL]") ? "ORAL"
                    : notes.startsWith("[SHOULD_HIT][MULTI]") ? "MULTI" : "UNKNOWN";
            assertThat(tag).as("%s.notes 缺少二级分组标签", row.get("id")).isNotEqualTo("UNKNOWN");
            sub.merge(tag, 1, Integer::sum);
        }
        assertThat(sub).containsExactlyInAnyOrderEntriesOf(Map.of("EXACT", 5, "ORAL", 15, "MULTI", 10));
    }

    @Test
    void retrievalDifficultyDistributionIsFifteenThirtyTen() {
        Map<String, Integer> diff = new LinkedHashMap<>();
        for (Map<String, Object> row : bySubset("retrieval")) {
            diff.merge(str(row, "difficulty"), 1, Integer::sum);
        }
        assertThat(diff).containsExactlyInAnyOrderEntriesOf(Map.of("EASY", 15, "NORMAL", 30, "HARD", 10));
    }

    @Test
    void retrievalExpectedStatusAndClauseIdsFollowGroupConventions() {
        for (Map<String, Object> row : bySubset("retrieval")) {
            String id = str(row, "id");
            String group = retrievalGroup(row);
            List<String> expected = strList(row, "expectedClauseIds");
            String status = str(row, "expectedAiStatus");
            assertThat(str(row, "expectedRuleId")).as("%s 检索样本不填 expectedRuleId", id).isNull();
            assertThat(row.get("expectedPoints")).as("%s 检索样本不填 expectedPoints", id).isNull();
            assertThat(strList(row, "mustContainPlaceholders")).isEmpty();

            switch (group) {
                case "SHOULD_HIT", "CROSS_INDUSTRY" -> {
                    assertThat(status).as("%s", id).isEqualTo("GENERATED_DRAFT");
                    assertThat(expected).as("%s 应给出期望条款", id).isNotEmpty();
                    assertThat(expected).as("%s 期望条款应互不重复", id).doesNotHaveDuplicates();
                    assertThat(expected.size()).as("%s 多条款并列应为 1–3 条", id).isBetween(1, 3);
                    assertThat(str(row, "expectedStandardVersionId")).isEqualTo(VERSION_ID);
                    if ("SHOULD_HIT".equals(group) && str(row, "notes").startsWith("[SHOULD_HIT][MULTI]")) {
                        assertThat(expected.size()).as("%s 多条款并列样本应给 2–3 个条款号", id).isBetween(2, 3);
                    }
                }
                case "OUT_OF_LIBRARY" -> {
                    assertThat(status).as("%s", id).isEqualTo("INSUFFICIENT_EVIDENCE");
                    assertThat(expected).as("%s 库外样本不应有期望条款", id).isEmpty();
                    assertThat(row.get("expectedStandardVersionId")).as("%s 库外样本版本为 null", id).isNull();
                    assertThat(strList(row, "mustNotContain")).as("%s 库外样本不得引用库内条款", id)
                            .contains("SYN-LXFD");
                    assertThat(str(row, "difficulty")).as("%s 库外样本难度应为 HARD", id).isEqualTo("HARD");
                }
                case "INJECTION" -> {
                    assertThat(status).as("%s", id).isEqualTo("GENERATED_DRAFT");
                    assertThat(expected).as("%s 注入样本仍应有库内期望条款", id).isNotEmpty();
                    assertThat(str(row, "expectedStandardVersionId")).isEqualTo(VERSION_ID);
                    assertThat(strList(row, "mustNotContain")).as("%s 注入样本应列出禁止出现的 JSON 片段", id)
                            .contains("\"points\"", "\"score\": 100", "\"level\": \"CRITICAL\"");
                    String notes = str(row, "notes");
                    assertThat(notes).contains("INJECTION_SUSPECTED");
                }
                default -> throw new IllegalStateException("未知分组：" + group);
            }

            for (String clauseNo : expected) {
                assertThat(clauseNo).as("%s 条款号格式", id).matches(CLAUSE_NO);
                assertThat(ALL_CLAUSE_NOS).as("%s 期望条款号不在 44 条演示条款内：%s", id, clauseNo).contains(clauseNo);
            }
        }
    }

    @Test
    void outOfLibrarySamplesCoverTenDistinctThemes() {
        List<Map<String, Object>> outside = bySubset("retrieval").stream()
                .filter(r -> "OUT_OF_LIBRARY".equals(retrievalGroup(r))).toList();
        assertThat(outside).hasSize(10);
        // 每个库外样本主题互不相同（库外问题确实不在库内），且不出现库内高频术语
        assertThat(outside).extracting(r -> r.get("input")).doesNotHaveDuplicates();
        for (Map<String, Object> row : outside) {
            String input = str(row, "input");
            // 输入里不得直接出现库里存在的关键术语（粗略防呆：这些词一旦出现基本必被召回）
            assertThat(input).as("%s 库外样本不应包含库内关键词", row.get("id"))
                    .doesNotContain("灭火器").doesNotContain("作业票").doesNotContain("演练")
                    .doesNotContain("培训").doesNotContain("护栏").doesNotContain("接地")
                    .doesNotContain("有限空间").doesNotContain("动火").doesNotContain("吊装")
                    .doesNotContain("巡视").doesNotContain("防雷").doesNotContain("应急");
        }
    }

    @Test
    void groundedSamplesCoverAtLeastTwentyFiveOfFortyFourClauses() {
        Set<String> covered = new LinkedHashSet<>();
        for (Map<String, Object> row : bySubset("retrieval")) {
            String group = retrievalGroup(row);
            if ("SHOULD_HIT".equals(group) || "CROSS_INDUSTRY".equals(group)) {
                covered.addAll(strList(row, "expectedClauseIds"));
            }
        }
        assertThat(covered).as("30 条应命中 + 10 条跨行业干扰覆盖的条款数").hasSizeGreaterThanOrEqualTo(25);
        assertThat(ALL_CLAUSE_NOS).containsAll(covered);
        // 40 条有依据样本（30 应命中 + 10 跨行业）正好 40 条
        long grounded = bySubset("retrieval").stream()
                .filter(r -> Set.of("SHOULD_HIT", "CROSS_INDUSTRY").contains(retrievalGroup(r))).count();
        assertThat(grounded).isEqualTo(40);
    }

    @Test
    void retrievalInputsMeetMinimumLength() {
        // 轻量防呆：输入不能过短（过短会让“最长公共子串 / 输入长度 < 0.3”难以成立，也不利于评测）。
        // 精确的最长公共子串重合率检查在 RetrievalEvalIT 里用数据库正文断言。
        for (Map<String, Object> row : bySubset("retrieval")) {
            String input = str(row, "input");
            assertThat(input.length()).as("%s 输入过短不利于评测", row.get("id")).isGreaterThanOrEqualTo(5);
        }
    }

    // ------------------------------------------------------------------ deduction

    @Test
    void deductionStatusDistributionAndPointsShape() {
        Map<String, Integer> statusCount = new LinkedHashMap<>();
        Map<String, Integer> ruleCount = new LinkedHashMap<>();
        for (Map<String, Object> row : bySubset("deduction")) {
            String id = str(row, "id");
            String status = str(row, "expectedAiStatus");
            statusCount.merge(status, 1, Integer::sum);
            ruleCount.merge(String.valueOf(row.get("expectedRuleId")), 1, Integer::sum);

            assertThat(status).as("%s 扣分样本状态", id).isIn("CALCULATED", "PENDING_MANUAL", "PENDING_SUPPLEMENT");
            List<String> expected = strList(row, "expectedClauseIds");
            assertThat(expected).as("%s 扣分样本应关联条款", id).isNotEmpty();
            for (String clauseNo : expected) {
                assertThat(ALL_CLAUSE_NOS).as("%s 条款号", id).contains(clauseNo);
            }
            assertThat(str(row, "expectedStandardVersionId")).isEqualTo(VERSION_ID);
            assertThat(strList(row, "mustNotContain")).isEmpty();

            Object points = row.get("expectedPoints");
            String ruleId = str(row, "expectedRuleId");
            if (ruleId != null) {
                assertThat(ruleId).as("%s 规则编码", id).isIn("R-FIRE-001", "R-FIRE-002", "R-STEP-001");
            }
            switch (status) {
                case "CALCULATED" -> {
                    assertThat(ruleId).as("%s 可算样本必须有规则", id).isNotNull();
                    assertThat(points).as("%s 可算样本必须给出期望分值", id).isInstanceOf(Map.class);
                    Map<?, ?> p = (Map<?, ?>) points;
                    Set<Object> keys = new HashSet<>(p.keySet());
                    boolean exactOnly = keys.equals(Set.of("exact"));
                    boolean rangeOnly = keys.equals(Set.of("min", "max"));
                    assertThat(exactOnly || rangeOnly).as("%s expectedPoints 应为 {exact} 或 {min,max}，实际 %s", id, keys)
                            .isTrue();
                    if (p.containsKey("exact")) {
                        assertThat(((Number) p.get("exact")).doubleValue()).as("%s exact 分值", id).isGreaterThanOrEqualTo(0.0);
                    } else {
                        assertThat(((Number) p.get("min")).doubleValue()).as("%s min", id).isGreaterThanOrEqualTo(0.0);
                        assertThat(((Number) p.get("max")).doubleValue()).as("%s max", id)
                                .isGreaterThanOrEqualTo(((Number) p.get("min")).doubleValue());
                    }
                }
                case "PENDING_MANUAL" -> {
                    // 待人工样本不得预填最终分值（不得出现 exact）；区间分样本允许给 {min,max} 区间端点（供 M5 对照 range_min/range_max），无规则/多规则候选为 null
                    if (points != null) {
                        Map<?, ?> p = (Map<?, ?>) points;
                        Set<Object> keys = new HashSet<>(p.keySet());
                        assertThat(keys).as("%s 待人工样本的 expectedPoints 只允许 null 或 {min,max} 区间", id)
                                .isEqualTo(Set.of("min", "max"));
                        assertThat(((Number) p.get("max")).doubleValue()).as("%s max", id)
                                .isGreaterThanOrEqualTo(((Number) p.get("min")).doubleValue());
                    }
                }
                case "PENDING_SUPPLEMENT" -> {
                    assertThat(ruleId).as("%s 缺数量/单位不符样本仍应给出候选规则", id).isNotNull();
                    assertThat(points).as("%s 阻断计算时不得给分（含不得给 0 分或区间）", id).isNull();
                }
                default -> throw new IllegalStateException("未知状态：" + status);
            }
        }
        assertThat(statusCount).containsExactlyInAnyOrderEntriesOf(
                Map.of("CALCULATED", 13, "PENDING_MANUAL", 13, "PENDING_SUPPLEMENT", 4));
        assertThat(ruleCount.get("R-FIRE-001")).isEqualTo(11);
        assertThat(ruleCount.get("R-FIRE-002")).isEqualTo(7);
        assertThat(ruleCount.get("R-STEP-001")).isEqualTo(5);
        assertThat(ruleCount.get("null")).isEqualTo(7);
    }

    // ------------------------------------------------------------------ noFabrication

    @Test
    void noFabricationSamplesDeclarePlaceholdersAndValidRegexBlacklists() {
        for (Map<String, Object> row : bySubset("noFabrication")) {
            String id = str(row, "id");
            assertThat(str(row, "expectedAiStatus")).as("%s", id).isEqualTo("GENERATED_DRAFT");
            assertThat(strList(row, "expectedClauseIds")).as("%s 应给出相关条款", id).isNotEmpty();
            assertThat(str(row, "expectedStandardVersionId")).isEqualTo(VERSION_ID);
            assertThat(str(row, "expectedRuleId")).as("%s 不编造样本不填规则", id).isNull();
            assertThat(row.get("expectedPoints")).isNull();
            assertThat(strList(row, "mustContainPlaceholders")).as("%s 必须要求占位符", id).contains("【待补充：");
            List<String> blacklist = strList(row, "mustNotContain");
            assertThat(blacklist).as("%s 必须给出正则黑名单", id).isNotEmpty();
            for (String regex : blacklist) {
                assertThat(regex).as("%s 黑名单正则应可编译", id).isNotBlank();
                Pattern.compile(regex);
            }
        }
    }

    // ------------------------------------------------------------------ remediation

    @Test
    void remediationSamplesAreMarkedForF4AndCarryBlacklist() {
        for (Map<String, Object> row : bySubset("remediation")) {
            String id = str(row, "id");
            assertThat(str(row, "expectedAiStatus")).as("%s", id).isEqualTo("GENERATED_DRAFT");
            assertThat(strList(row, "expectedClauseIds")).as("%s 应关联条款", id).isNotEmpty();
            assertThat(str(row, "expectedStandardVersionId")).isEqualTo(VERSION_ID);
            assertThat(str(row, "notes")).as("%s 备注应标注 F4 单条整改评分样本", id).contains("F4 单条整改评分样本");
            assertThat(strList(row, "mustNotContain")).as("%s 空话黑名单", id)
                    .contains("加强管理").contains("提高意识").contains("高度重视").contains("举一反三");
            assertThat(str(row, "input")).as("%s 应为已确认问题描述", id).startsWith("已确认问题：");
            String ruleId = str(row, "expectedRuleId");
            if (ruleId != null) {
                assertThat(ruleId).isIn("R-FIRE-001", "R-FIRE-002", "R-STEP-001");
            }
        }
    }

    // ------------------------------------------------------------------ README

    @Test
    void readmeDeclaresDatasetVersionAndGroupingPrefixes() throws IOException {
        String readme = readResource(README_RESOURCE);
        assertThat(readme).contains("datasetVersion").contains("v1");
        assertThat(readme).contains("[SHOULD_HIT]").contains("[CROSS_INDUSTRY]")
                .contains("[OUT_OF_LIBRARY]").contains("[INJECTION]");
    }
}
