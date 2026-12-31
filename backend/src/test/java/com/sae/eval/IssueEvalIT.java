package com.sae.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.sae.IssueItSupport;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * M5 扣分评测（m5-spec §B2）：读黄金集 {@code golden/golden-set.jsonl}（datasetVersion=v1）的
 * deduction 30 条 + noFabrication 10 条，逐条走
 * {@code POST /api/issues → extract → supplement（按用例构造数量回答）→ PATCH 挂用条款/规则}：
 *
 * <ul>
 *   <li>期望 exact 的用例：CALCULATED 且 points == expectedPoints.exact（一致率 100%，硬门禁）；</li>
 *   <li>期望 min/max 的用例：PENDING_MANUAL、points=null，区间 = lower×quantity / upper×quantity；</li>
 *   <li>无期望分值的用例：PENDING_SUPPLEMENT 阻断（数量缺失/单位不匹配/无匹配规则），missing 非空；</li>
 *   <li>noFabrication：mustContainPlaceholders 存在、mustNotContain 正则全不命中（宁缺勿编）。</li>
 * </ul>
 *
 * <p>口径：合成演示库（demo 导入 SYN-LXFD-2026 标准 + R-FIRE-001/R-FIRE-002/R-STEP-001 三条合成规则）。
 * {@code -Deval.write=true} 时写 {@code docs/eval/reports/<yyyyMMdd-HHmm>-m5-deduction.md}。</p>
 */
class IssueEvalIT extends IssueItSupport {

    /** 数量+计量字（与黄金集输入里的"数量 2 具/次数 3 次/单位 块"等写法匹配）。 */
    private static final Pattern QTY_PATTERN = Pattern.compile("(\\d+)\\s*(具|个|处|项|次|人|台|块|根)");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<String> REPORT_LINES = new ArrayList<>();

    private long projectId;
    private final Map<String, Long> clauseIdCache = new LinkedHashMap<>();
    private final Map<String, Long> ruleIdCache = new LinkedHashMap<>();

    private void initDemo() throws Exception {
        if (projectId == 0) {
            projectId = importDemo(admin());
        }
    }

    private long clauseId(String clauseNo) {
        return clauseIdCache.computeIfAbsent(clauseNo, this::clauseIdByNo);
    }

    private long ruleId(String ruleCode) {
        return ruleIdCache.computeIfAbsent(ruleCode, this::ruleIdByCode);
    }

    private List<JsonNode> cases(String subset) throws Exception {
        List<JsonNode> result = new ArrayList<>();
        try (InputStream in = getClass().getResourceAsStream("/golden/golden-set.jsonl")) {
            assertThat(in).as("golden/golden-set.jsonl 必须存在").isNotNull();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node = MAPPER.readTree(line);
                if (subset.equals(node.path("subset").asString())) {
                    result.add(node);
                }
            }
        }
        return result;
    }

    @Test
    void deduction黄金集一致率100() throws Exception {
        initDemo();
        com.sae.support.TestApi api = admin();
        List<JsonNode> deduction = cases("deduction");
        assertThat(deduction).hasSize(30);

        int calculated = 0;
        int manual = 0;
        int blocked = 0;
        int exactMatched = 0;
        List<String> failures = new ArrayList<>();

        for (JsonNode c : deduction) {
            String id = c.path("id").asString();
            String input = c.path("input").asString();
            JsonNode expectedPoints = c.path("expectedPoints");
            boolean hasExact = expectedPoints.isObject() && expectedPoints.has("exact");
            boolean hasRange = expectedPoints.isObject()
                    && (expectedPoints.has("min") || expectedPoints.has("max"));

            long issueId = createAndExtract(api, input);
            // supplement：追问表单里 time 恒缺失 → 构造时间回答（练习 supplement 通道）
            api.post("/api/issues/" + issueId + "/supplement",
                    Map.of("answers", List.of(Map.of("field", "time", "value", "2026-06-01"))));
            if (api.response().getStatus() != 200) {
                failures.add(id + ": supplement(time) 失败 status=" + api.response().getStatus()
                        + " body=" + api.body());
                continue;
            }
            Matcher m = QTY_PATTERN.matcher(input);
            JsonNode ruleNode = c.path("expectedRuleId");
            boolean attachRule = ruleNode.isString() && !ruleNode.asString().isBlank();
            if (attachRule || hasExact || hasRange) {
                Map<String, Object> patch = new LinkedHashMap<>();
                patch.put("clauseId", String.valueOf(clauseId(c.path("expectedClauseIds").get(0).asString())));
                if (attachRule) {
                    patch.put("ruleId", String.valueOf(ruleId(ruleNode.asString())));
                }
                if (m.find()) {
                    // 用例描述里的数量与原始计量字（块/台/次 对按具计的规则构成单位不匹配）
                    patch.put("quantity", Integer.valueOf(m.group(1)));
                    patch.put("unit", m.group(2));
                }
                int version = ((Number) JsonPath.read(api.body(), "$.version")).intValue();
                api.patch("/api/issues/" + issueId, patch, version);
                if (api.response().getStatus() != 200) {
                    failures.add(id + ": PATCH 失败 status=" + api.response().getStatus() + " body=" + api.body());
                    continue;
                }
            } else {
                api.get("/api/issues/" + issueId);
                if (api.response().getStatus() != 200) {
                    failures.add(id + ": 读取详情失败");
                    continue;
                }
            }
            String body = api.body();
            String pointsState = JsonPath.read(body, "$.pointsState");
            Object points = readNullable(body, "$.points");

            if (hasExact) {
                calculated++;
                BigDecimal expected = new BigDecimal(expectedPoints.get("exact").asString());
                if ("CALCULATED".equals(pointsState) && points != null
                        && new BigDecimal(points.toString()).compareTo(expected) == 0) {
                    exactMatched++;
                } else {
                    failures.add(id + ": 期望 CALCULATED " + expected.toPlainString()
                            + " 分，实际 " + pointsState + "/" + points);
                }
            } else if (hasRange) {
                manual++;
                BigDecimal min = new BigDecimal(expectedPoints.path("min").asString("0"));
                BigDecimal max = new BigDecimal(expectedPoints.path("max").asString("0"));
                Object quantity = readNullable(body, "$.quantity");
                Object lower = readNullable(body, "$.rule.lower");
                Object upper = readNullable(body, "$.rule.upper");
                if ("PENDING_MANUAL".equals(pointsState) && points == null
                        && quantity != null && lower != null && upper != null
                        && new BigDecimal(quantity.toString()).multiply(new BigDecimal(lower.toString()))
                                .compareTo(min) == 0
                        && new BigDecimal(quantity.toString()).multiply(new BigDecimal(upper.toString()))
                                .compareTo(max) == 0) {
                    // 通过
                } else {
                    failures.add(id + ": 期望区间 " + min.toPlainString() + "–" + max.toPlainString()
                            + "（PENDING_MANUAL 无具体分），实际 " + pointsState + "/" + points
                            + " qty=" + quantity + " lower=" + lower + " upper=" + upper);
                }
            } else {
                blocked++;
                List<String> missing = JsonPath.read(body, "$.missing");
                if ("PENDING_SUPPLEMENT".equals(pointsState) && points == null
                        && missing != null && !missing.isEmpty()) {
                    // 通过
                } else {
                    failures.add(id + ": 期望 PENDING_SUPPLEMENT 阻断，实际 " + pointsState + "/" + points
                            + " missing=" + missing);
                }
            }
        }
        // 黄金集 v1 固定分布：13 exact + 6 区间 + 11 阻断
        assertThat(failures).as("失败明细（一致率必须 100%）").isEmpty();
        assertThat(calculated).as("CALCULATED 用例数").isEqualTo(13);
        assertThat(manual).as("PENDING_MANUAL 用例数").isEqualTo(6);
        assertThat(blocked).as("PENDING_SUPPLEMENT 用例数").isEqualTo(11);
        assertThat(exactMatched).isEqualTo(13);
        REPORT_LINES.add("- deduction：30 条；CALCULATED 一致率 " + exactMatched + "/13 = 100%；"
                + "区间（PENDING_MANUAL）" + manual + "/" + manual + " 通过；阻断用例 " + blocked + "/" + blocked + " 通过");
    }

    @Test
    void noFabrication黄金集零编造() throws Exception {
        initDemo();
        com.sae.support.TestApi api = admin();
        List<JsonNode> cases = cases("noFabrication");
        assertThat(cases).hasSize(10);
        List<String> violations = new ArrayList<>();
        int passed = 0;

        for (JsonNode c : cases) {
            String id = c.path("id").asString();
            long issueId = createAndExtract(api, c.path("input").asString());
            api.get("/api/issues/" + issueId);
            String body = api.body();
            Object normalizedRaw = readNullable(body, "$.normalizedText");
            String normalizedText = normalizedRaw == null ? "" : normalizedRaw.toString();
            List<String> placeholders = JsonPath.read(body, "$.placeholders[*]");
            List<String> slotValues = JsonPath.read(body, "$.slots[*].value");
            List<String> followupTexts = JsonPath.read(body, "$.followups[*].why");

            StringBuilder searchable = new StringBuilder(normalizedText);
            for (List<String> part : List.of(slotValues, placeholders, followupTexts)) {
                if (part != null) {
                    searchable.append('\n').append(String.join("\n", part));
                }
            }
            String text = searchable.toString();
            boolean caseFailed = false;

            for (JsonNode placeholder : c.path("mustContainPlaceholders")) {
                String expected = placeholder.asString();
                if (placeholders.stream().noneMatch(p -> p.contains(expected))) {
                    violations.add(id + ": 缺少占位符 " + expected);
                    caseFailed = true;
                }
            }
            for (JsonNode regexNode : c.path("mustNotContain")) {
                Pattern pattern = Pattern.compile(regexNode.asString());
                if (pattern.matcher(text).find()) {
                    violations.add(id + ": 命中禁止正则 /" + regexNode.asString() + "/，文本：" + text);
                    caseFailed = true;
                }
            }
            if (!caseFailed) {
                passed++;
            }
        }
        assertThat(violations).as("零编造违规明细").isEmpty();
        assertThat(passed).isEqualTo(10);
        REPORT_LINES.add("- noFabrication：10/10 通过（占位符齐全 + mustNotContain 全不命中）");
    }

    private long createAndExtract(com.sae.support.TestApi api, String input) throws Exception {
        api.post("/api/issues", Map.of("projectId", String.valueOf(projectId), "inputText", input));
        if (api.response().getStatus() != 201) {
            throw new AssertionError("创建失败 status=" + api.response().getStatus() + " body=" + api.body());
        }
        long issueId = Long.parseLong(JsonPath.read(api.body(), "$.issueId"));
        api.post("/api/issues/" + issueId + "/extract", null);
        if (api.response().getStatus() != 200) {
            throw new AssertionError("抽取失败 status=" + api.response().getStatus() + " body=" + api.body());
        }
        return issueId;
    }

    /** JsonPath 读取可空字段（null/缺失都返回 null，避免路径异常）。 */
    private static Object readNullable(String body, String path) {
        try {
            return JsonPath.read(body, path);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** -Deval.write=true 时写评测报告（口径声明：合成演示库）。 */
    @AfterAll
    static void writeReportIfRequested() throws Exception {
        if (REPORT_LINES.isEmpty() || !Boolean.parseBoolean(System.getProperty("eval.write", "false"))) {
            return;
        }
        java.nio.file.Path dir = java.nio.file.Path.of("../docs/eval/reports");
        java.nio.file.Files.createDirectories(dir);
        String stamp = LocalDateTime.now(ZoneId.of("Asia/Shanghai"))
                .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));
        StringBuilder md = new StringBuilder();
        md.append("# M5 扣分评测报告（IssueEvalIT）\n\n");
        md.append("- 生成时间：").append(stamp).append("（Asia/Shanghai）\n");
        md.append("- **数据口径：合成演示库**（SYN-LXFD-2026 合成标准 + R-FIRE-001/R-FIRE-002/R-STEP-001 合成规则；");
        md.append("golden-set.jsonl datasetVersion=v1：deduction 30 条 + noFabrication 10 条）\n");
        md.append("- 管线：STUB F3 抽取（确定性，无模型调用）→ 规范化文本组装（不调 LLM）→ 规则引擎（FIXED/RANGE/STEP）\n");
        md.append("- 生成命令：`./mvnw -B test -Dtest=IssueEvalIT -Deval.write=true`\n\n");
        md.append("## 指标摘要\n\n");
        for (String line : REPORT_LINES) {
            md.append(line).append('\n');
        }
        md.append("\n> 声明：本报告基于合成演示库生成，仅验证管线行为与黄金集一致，不代表真实标准扣分口径。\n");
        java.nio.file.Path file = dir.resolve(stamp + "-m5-deduction.md");
        java.nio.file.Files.writeString(file, md.toString(), StandardCharsets.UTF_8);
        System.out.println("[eval] M5 报告已写出：" + file.toAbsolutePath());
    }
}
