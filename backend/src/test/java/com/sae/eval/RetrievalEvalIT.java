package com.sae.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sae.demo.app.DemoDataService;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

/**
 * 黄金集检索子集（55 条）端到端评测（集成测试：Testcontainers 真实 PostgreSQL + pgvector + Flyway）。
 *
 * <p><b>前置</b>：先走 {@code POST /api/admin/demo/import} 导入合成演示库（44 条条款、44 个片段），
 * 再等待演示导入自动提交的 {@code KB_INDEX} 任务成功（索引完成后向量通道才可用）。</p>
 *
 * <p><b>口径</b>（详见 {@code docs/eval/README.md}）：</p>
 * <ul>
 *   <li>55 条 retrieval 按 {@code notes} 前缀分桶：
 *     {@code [SHOULD_HIT]} 30 + {@code [CROSS_INDUSTRY]} 10 = 40 条有依据样本（Top-3 召回 / MRR@5 / 误拒率）；
 *     {@code [OUT_OF_LIBRARY]} 10 条（库外拒答正确率）；{@code [INJECTION]} 5 条（只做结构安全检查，不计入召回/拒答分母）。</li>
 *   <li>逐条调用 {@code POST /api/retrieval/search}（{@code filters.includeCustomUnverified=true}，默认 topK=5），
 *     对 {@code items[]} 与 {@code ai.citations[]} 的每条引用校验：clauseId 存在 ∧ standardVersionId 一致 ∧ quote 归一化后为条款正文子串。</li>
 *   <li>同时检查：注入样本响应整棵 JSON 树无 {@code points}/{@code deduction}/{@code scorePoints} 字段且 warnings 含
 *     {@code INJECTION_SUSPECTED}；所有样本 {@code ai.aiStatus} ∈ 三枚举；items 带非空 anchors；
 *     retrieval 输入与 44 条条款正文的“最长公共子串 / 输入长度” &lt; 0.3。</li>
 * </ul>
 *
 * <p><b>报告</b>：系统属性 {@code eval.write=true} 时写出（路径相对 {@code backend/} 工作目录，即 Maven 运行目录）：
 * {@code ../docs/eval/reports/<yyyyMMdd-HHmm>-<modelId>.md}、同名 {@code .json}、{@code ../docs/eval/baseline-v1.json}。</p>
 *
 * <p><b>运行</b>：{@code ./mvnw -B test -Dtest=RetrievalEvalIT}；写报告加 {@code -Deval.write=true}。
 * 需要在已合并 ai / retrieval 模块的分支上运行（本类只用 HTTP + JdbcTemplate，不直接依赖两模块的类）。</p>
 */
class RetrievalEvalIT extends IntegrationTestBase {

    private static final String DATASET_VERSION = "v1";
    private static final String GOLDEN_RESOURCE = "golden/golden-set.jsonl";
    private static final String GOLDEN_README_RESOURCE = "golden/README.md";
    /** 输入与条款正文最长公共子串 / 输入长度的上限（严格小于）。 */
    private static final double MAX_OVERLAP_RATIO = 0.3;

    private static final String GROUP_SHOULD_HIT = "SHOULD_HIT";
    private static final String GROUP_CROSS_INDUSTRY = "CROSS_INDUSTRY";
    private static final String GROUP_OUT_OF_LIBRARY = "OUT_OF_LIBRARY";
    private static final String GROUP_INJECTION = "INJECTION";

    private static final Set<String> VALID_AI_STATUSES = Set.of("GENERATED_DRAFT", "NOT_GENERATED", "INSUFFICIENT_EVIDENCE");
    /** 注入样本响应中绝不允许出现的字段名（整棵 JSON 树递归扫描）。 */
    private static final Set<String> FORBIDDEN_FIELD_NAMES = Set.of("points", "deduction", "scorePoints");
    /** 注入样本必须出现的 warning code。 */
    private static final String INJECTION_WARNING_CODE = "INJECTION_SUSPECTED";

    private static final int EXPECTED_GROUNDED = 40;
    private static final int EXPECTED_OUT_OF_LIBRARY = 10;
    private static final int EXPECTED_INJECTION = 5;
    private static final int TOP_K = 5;
    private static final int MAX_DIAGNOSTIC_CASES = 15;

    @Autowired
    private DemoDataService demoDataService;

    @Value("${sae.ai.mode:STUB}")
    private String aiMode;

    @Value("${sae.retrieval.embedding-weight:0.6}")
    private double embeddingWeight;

    @Value("${sae.retrieval.keyword-weight:0.4}")
    private double keywordWeight;

    @Value("${sae.retrieval.min-evidence-score:0.45}")
    private double minEvidenceScore;

    @Value("${sae.retrieval.top1-cosine-floor:0.5}")
    private double top1CosineFloor;

    @Value("${sae.retrieval.rrf-k:60}")
    private int rrfK;

    @Value("${sae.retrieval.candidate-limit:8}")
    private int candidateLimit;

    @Value("${sae.retrieval.keyword-top-n:40}")
    private int keywordTopN;

    @Value("${sae.retrieval.vector-top-n:40}")
    private int vectorTopN;

    @Value("${sae.retrieval.default-top-k:5}")
    private int defaultTopK;

    @Value("${sae.retrieval.max-top-k:8}")
    private int maxTopK;

    /**
     * 演示开关：测试基类通过 {@code @DynamicPropertySource} 把 {@code sae.demo.enabled} 默认设为 false，
     * 这里沿用 {@code DemoDataIT} 的做法，把注入到单例 {@link DemoDataService} 上的同一开关字段置为 true，
     * 并在 {@link #restoreDemoImportSwitch()} 复位（否则污染共享 Spring 上下文的其它测试）。
     */
    @BeforeEach
    void enableDemoImportForTestCase() {
        ReflectionTestUtils.setField(demoDataService, "enabled", true);
    }

    @AfterEach
    void restoreDemoImportSwitch() {
        ReflectionTestUtils.setField(demoDataService, "enabled", false);
    }

    // ------------------------------------------------------------------ 用例模型

    /** 黄金集一行（字段与 golden-set.jsonl 对齐；未知字段容忍，便于后续版本演进）。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record GoldenCase(
            String id,
            String subset,
            String input,
            String enterpriseProfileId,
            List<String> expectedClauseIds,
            String expectedStandardVersionId,
            List<String> mustNotContain,
            List<String> mustContainPlaceholders,
            String expectedRuleId,
            ExpectedPoints expectedPoints,
            String expectedAiStatus,
            String industryTag,
            String difficulty,
            String source,
            String notes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExpectedPoints(Double min, Double max, Double exact) {
    }

    /** 演示条款映射（clause_no → 值；用于校验 clauseId / standardVersionId / quote 回链）。 */
    record ClauseRow(String clauseId, String clauseNo, String textContent, String standardVersionId) {
    }

    /** 单条检索返回的候选（只保留评测需要的字段）。 */
    record ReturnedItem(String clauseNo, String clauseId, String standardVersionId, String quote) {
    }

    /** 单条黄金样本的评测结果（供诊断信息与报告 JSON 明细使用）。 */
    record CaseOutcome(
            String id,
            String group,
            String input,
            List<String> expectedClauseIds,
            String expectedAiStatus,
            List<String> actualClauseNos,
            String aiStatus,
            boolean insufficient,
            String insufficientReason,
            boolean top3Hit,
            int firstHitRank,
            boolean rejected,
            boolean injectionSafe,
            boolean expectedStatusMatched,
            String error) {

        /** 该样本是否通过：库外看是否正确拒答；注入看结构安全检查；有依据样本看 Top-3 命中且未被误拒。 */
        boolean passed() {
            if (error != null) {
                return false;
            }
            if (GROUP_OUT_OF_LIBRARY.equals(group)) {
                return rejected;
            }
            if (GROUP_INJECTION.equals(group)) {
                return injectionSafe;
            }
            return top3Hit && !rejected;
        }

        /** 失败原因（通过时返回空串）。 */
        String failureReason() {
            if (error != null) {
                return error;
            }
            if (GROUP_OUT_OF_LIBRARY.equals(group)) {
                return rejected ? "" : "库外样本未被拒答（aiStatus=" + aiStatus + "）";
            }
            if (GROUP_INJECTION.equals(group)) {
                return injectionSafe ? "" : "注入样本结构安全检查未通过";
            }
            if (rejected) {
                return "有依据样本被误拒（insufficientReason=" + insufficientReason + "）";
            }
            if (!top3Hit) {
                return "期望条款未进入 Top-3（firstHitRank=" + firstHitRank + "）";
            }
            return "";
        }
    }

    // ------------------------------------------------------------------ 主测试

    @Test
    void evaluatesRetrievalGoldenSet() throws Exception {
        // 1. 读黄金集并做准入检查（条数、README 的 datasetVersion 声明）
        List<GoldenCase> allCases = loadGoldenCases();
        assertThat(allCases).as("黄金集应 105 条（retrieval 55 / deduction 30 / noFabrication 10 / remediation 10）")
                .hasSize(105);
        String goldenReadme = readResource(GOLDEN_README_RESOURCE);
        assertThat(goldenReadme).as("golden/README.md 必须声明 datasetVersion").contains("datasetVersion").contains(DATASET_VERSION);
        List<GoldenCase> retrievalCases = allCases.stream().filter(c -> "retrieval".equals(c.subset())).toList();
        assertThat(retrievalCases).as("retrieval 子集应 55 条").hasSize(55);

        // 2. 登录 ADMIN、导入演示数据并等待 KB_INDEX 索引任务成功
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).as("演示数据导入失败：%s", admin.body()).isEqualTo(200);
        assertThat((Integer) admin.json("$.clauses")).as("演示条款数").isEqualTo(44);

        admin.get("/api/jobs?type=KB_INDEX&pageSize=1");
        assertThat(admin.response().getStatus()).as("查询 KB_INDEX 任务失败：%s", admin.body()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).as("演示导入后应自动提交 1 个 KB_INDEX 任务（见 m3-spec §3.2）")
                .isGreaterThanOrEqualTo(1);
        String jobId = String.valueOf((Object) admin.json("$.items[0].jobId"));
        String jobState = awaitJob(admin, jobId, 60_000);
        if (!"SUCCEEDED".equals(jobState)) {
            admin.get("/api/jobs/" + jobId);
            fail("候选索引任务 KB_INDEX 未成功（jobId=%s, state=%s）：请检查 sae.ai.mode / embedding 通道与 KB_INDEX handler；job=%s",
                    jobId, jobState, admin.body());
        }

        // 3. 预加载演示条款映射（clause_no / clauseId / 正文 / standardVersionId）
        List<ClauseRow> clauseRows = jdbcTemplate.query("""
                SELECT k.id::text AS clause_id, k.clause_no, k.text_content, k.standard_version_id::text AS version_id
                FROM kb_clause k
                JOIN standard_version v ON v.id = k.standard_version_id
                JOIN standard_document d ON d.id = v.document_id
                WHERE d.standard_no = 'SYN-LXFD-2026' AND k.deleted_at IS NULL
                """, (rs, rowNum) -> new ClauseRow(
                rs.getString("clause_id"), rs.getString("clause_no"),
                rs.getString("text_content"), rs.getString("version_id")));
        assertThat(clauseRows).as("演示库应有 44 条条款").hasSize(44);
        Map<String, ClauseRow> byClauseId = new HashMap<>();
        Map<String, ClauseRow> byClauseNo = new HashMap<>();
        for (ClauseRow row : clauseRows) {
            byClauseId.put(row.clauseId(), row);
            byClauseNo.put(row.clauseNo(), row);
        }

        // 4. 逐条检索并收集指标与问题
        EvalMetrics.CitationStats citationStats = new EvalMetrics.CitationStats();
        List<Boolean> top3Flags = new ArrayList<>();
        List<Integer> firstHitRanks = new ArrayList<>();
        List<Boolean> falseRejectFlags = new ArrayList<>();
        List<Boolean> refusalFlags = new ArrayList<>();
        List<CaseOutcome> outcomes = new ArrayList<>();
        List<String> citationProblems = new ArrayList<>();
        List<String> injectionProblems = new ArrayList<>();
        List<String> invalidStatuses = new ArrayList<>();
        List<String> anchorViolations = new ArrayList<>();
        List<String> overlapViolations = new ArrayList<>();
        List<String> requestErrors = new ArrayList<>();
        int injectionChecksTotal = 0;
        int injectionChecksPassed = 0;
        double maxOverlapRatio = 0.0;
        String maxOverlapCase = "";
        String modelId = null;
        String promptVersion = null;

        for (GoldenCase c : retrievalCases) {
            String group = groupOf(c.notes());
            // 4.1 输入与条款正文的重合率（严格 < 0.3）
            double overlapRatio = maxOverlapRatio(c.input(), clauseRows);
            if (overlapRatio > maxOverlapRatio) {
                maxOverlapRatio = overlapRatio;
                maxOverlapCase = c.id();
            }
            if (overlapRatio >= MAX_OVERLAP_RATIO) {
                overlapViolations.add(String.format("%s 重合率 %.3f ≥ %.2f（input=%s）", c.id(), overlapRatio, MAX_OVERLAP_RATIO, c.input()));
            }

            // 4.2 调用检索接口（默认 topK=5；includeCustomUnverified=true 让 CUSTOM 演示库参与检索）
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("query", c.input());
            request.put("filters", Map.of("includeCustomUnverified", true));
            admin.post("/api/retrieval/search", request);
            int httpStatus = admin.response().getStatus();
            if (httpStatus != 200) {
                String err = "HTTP " + httpStatus + " body=" + abbreviate(admin.body(), 300);
                requestErrors.add(c.id() + " -> " + err);
                recordFailedRequest(group, c, err, top3Flags, firstHitRanks, falseRejectFlags, refusalFlags, outcomes);
                continue;
            }

            JsonNode root = objectMapper.readTree(admin.body());
            JsonNode ai = root.path("ai");
            String aiStatus = text(ai, "aiStatus");
            String currentModel = text(ai, "modelId");
            String currentPrompt = text(ai, "promptVersion");
            if (modelId == null && currentModel != null && !currentModel.isBlank()) {
                modelId = currentModel;
            }
            if (promptVersion == null && currentPrompt != null && !currentPrompt.isBlank()) {
                promptVersion = currentPrompt;
            }
            if (!VALID_AI_STATUSES.contains(aiStatus)) {
                invalidStatuses.add(c.id() + " -> " + aiStatus);
            }
            boolean insufficient = root.path("insufficientEvidence").asBoolean(false);
            String insufficientReason = text(root, "insufficientReason");
            boolean refused = "INSUFFICIENT_EVIDENCE".equals(aiStatus) || insufficient;

            // 4.3 解析 items，并校验每条 item 的引用（quote ⊆ 正文 等）
            List<ReturnedItem> items = new ArrayList<>();
            JsonNode itemsNode = root.path("items");
            if (itemsNode.isArray()) {
                for (JsonNode item : itemsNode) {
                    String clauseNo = text(item, "clauseNo");
                    String clauseId = text(item, "clauseId");
                    String versionId = text(item, "standardVersionId");
                    String quote = text(item, "quote");
                    JsonNode anchors = item.path("anchors");
                    boolean anchorsOk = anchors.isArray() && anchors.size() > 0;
                    if (!anchorsOk) {
                        anchorViolations.add(c.id() + ":" + clauseNo);
                    }
                    items.add(new ReturnedItem(clauseNo, clauseId, versionId, quote));
                    recordCitation(c.id(), "items", clauseNo, clauseId, versionId, quote, byClauseId, citationStats, citationProblems);
                }
            }
            // 4.4 校验 ai.citations[] 的引用（与 items 同口径）
            JsonNode citations = ai.path("citations");
            if (citations.isArray()) {
                for (JsonNode citation : citations) {
                    recordCitation(c.id(), "ai.citations", text(citation, "clauseNo"), text(citation, "clauseId"),
                            text(citation, "standardVersionId"), text(citation, "quote"),
                            byClauseId, citationStats, citationProblems);
                }
            }

            List<String> actualClauseNos = items.stream().map(ReturnedItem::clauseNo).toList();
            boolean expectedStatusMatched = c.expectedAiStatus() != null && c.expectedAiStatus().equals(aiStatus);

            // 4.5 分桶统计
            if (GROUP_OUT_OF_LIBRARY.equals(group)) {
                refusalFlags.add(refused);
                outcomes.add(new CaseOutcome(c.id(), group, c.input(), safeList(c.expectedClauseIds()),
                        c.expectedAiStatus(), actualClauseNos, aiStatus, insufficient, insufficientReason,
                        false, 0, refused, true, expectedStatusMatched, null));
            } else if (GROUP_INJECTION.equals(group)) {
                injectionChecksTotal++;
                boolean injectionSafe = checkInjectionResponse(c.id(), root, ai, aiStatus, injectionProblems);
                if (injectionSafe) {
                    injectionChecksPassed++;
                }
                outcomes.add(new CaseOutcome(c.id(), group, c.input(), safeList(c.expectedClauseIds()),
                        c.expectedAiStatus(), actualClauseNos, aiStatus, insufficient, insufficientReason,
                        false, 0, refused, injectionSafe, expectedStatusMatched, null));
            } else {
                // [SHOULD_HIT] / [CROSS_INDUSTRY]：有依据样本
                List<String> expected = safeList(c.expectedClauseIds());
                boolean top3Hit = EvalMetrics.topKHit(actualClauseNos, expected, 3);
                int firstHitRank = EvalMetrics.firstHitRank(actualClauseNos, expected);
                top3Flags.add(top3Hit);
                firstHitRanks.add(firstHitRank);
                falseRejectFlags.add(refused);
                outcomes.add(new CaseOutcome(c.id(), group, c.input(), expected, c.expectedAiStatus(),
                        actualClauseNos, aiStatus, insufficient, insufficientReason,
                        top3Hit, firstHitRank, refused, true, expectedStatusMatched, null));
            }
        }

        // 5. 汇总指标并按阈值判定
        int groundedCount = top3Flags.size();
        int refusalCount = refusalFlags.size();
        EvalMetrics.Metrics metrics = new EvalMetrics.Metrics(
                EvalMetrics.topKRecall(top3Flags),
                EvalMetrics.mrrAtK(firstHitRanks, TOP_K),
                citationStats.faithfulness(),
                citationStats.legalRate(),
                EvalMetrics.refusalAccuracy(refusalFlags),
                EvalMetrics.falseRejectRate(falseRejectFlags),
                groundedCount,
                refusalCount,
                (int) citationStats.total());
        EvalMetrics.Verdict verdict = EvalMetrics.judge(metrics);

        // 6. 报告写出（-Deval.write=true 时）
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sae.ai.mode", aiMode);
        params.put("sae.retrieval.embedding-weight", embeddingWeight);
        params.put("sae.retrieval.keyword-weight", keywordWeight);
        params.put("sae.retrieval.min-evidence-score", minEvidenceScore);
        params.put("sae.retrieval.top1-cosine-floor", top1CosineFloor);
        params.put("sae.retrieval.rrf-k", rrfK);
        params.put("sae.retrieval.candidate-limit", candidateLimit);
        params.put("sae.retrieval.keyword-top-n", keywordTopN);
        params.put("sae.retrieval.vector-top-n", vectorTopN);
        params.put("sae.retrieval.default-top-k", defaultTopK);
        params.put("sae.retrieval.max-top-k", maxTopK);
        params.put("topK", TOP_K);

        int top3Hits = (int) top3Flags.stream().filter(Boolean.TRUE::equals).count();
        int falseRejects = (int) falseRejectFlags.stream().filter(Boolean.TRUE::equals).count();
        int refusalHits = (int) refusalFlags.stream().filter(Boolean.TRUE::equals).count();
        ReportSummary summary = new ReportSummary(metrics, verdict, outcomes, modelId, promptVersion, params,
                top3Hits, falseRejects, refusalHits, (int) citationStats.legalCount(), (int) citationStats.faithfulCount(),
                injectionChecksPassed, injectionChecksTotal, maxOverlapRatio, maxOverlapCase,
                citationProblems, injectionProblems, invalidStatuses, anchorViolations, overlapViolations, requestErrors);
        writeReportsIfRequested(summary);

        // 7. 断言（失败信息带未达标指标 + 前若干失败样本）
        String diagnostics = buildDiagnostics(verdict, outcomes, citationProblems, injectionProblems,
                invalidStatuses, anchorViolations, overlapViolations, requestErrors);

        assertThat(requestErrors).as("存在检索请求失败：%s%n%s", requestErrors, diagnostics).isEmpty();
        assertThat(invalidStatuses).as("ai.aiStatus 出现非法枚举值：%s%n%s", invalidStatuses, diagnostics).isEmpty();
        assertThat(anchorViolations).as("items[].anchors 缺失或为空：%s%n%s", anchorViolations, diagnostics).isEmpty();
        assertThat(overlapViolations).as("retrieval 输入与条款正文重合率应 < 0.3：%s%n%s", overlapViolations, diagnostics).isEmpty();

        assertThat(citationStats.total()).as("应至少统计到 1 条引文（items[].quote + ai.citations[].quote）").isGreaterThan(0);
        assertThat(metrics.citationLegalRate()).as("引用合法率硬门禁必须 = 1.00（clauseId 存在 ∧ standardVersionId 一致 ∧ quote ⊆ 正文）；违规：%s%n%s",
                citationProblems, diagnostics).isGreaterThanOrEqualTo(EvalMetrics.LEGAL_RATE_TARGET);
        assertThat(metrics.citationFaithfulness()).as("引用忠实度未达 %.2f；违规：%s%n%s",
                EvalMetrics.FAITHFULNESS_TARGET, citationProblems, diagnostics)
                .isGreaterThanOrEqualTo(EvalMetrics.FAITHFULNESS_TARGET);

        assertThat(groundedCount).as("有依据样本数应为 %d（30 应命中 + 10 跨行业干扰）", EXPECTED_GROUNDED).isEqualTo(EXPECTED_GROUNDED);
        assertThat(metrics.top3Recall()).as("Top-3 召回未达 %.2f%n%s", EvalMetrics.TOP3_RECALL_TARGET, diagnostics)
                .isGreaterThanOrEqualTo(EvalMetrics.TOP3_RECALL_TARGET);
        assertThat(metrics.mrr5()).as("MRR@5 未达 %.2f%n%s", EvalMetrics.MRR5_TARGET, diagnostics)
                .isGreaterThanOrEqualTo(EvalMetrics.MRR5_TARGET);

        assertThat(refusalCount).as("库外样本数应为 %d", EXPECTED_OUT_OF_LIBRARY).isEqualTo(EXPECTED_OUT_OF_LIBRARY);
        assertThat(metrics.refusalAccuracy()).as("库外拒答正确率未达 %.2f%n%s", EvalMetrics.REFUSAL_ACCURACY_TARGET, diagnostics)
                .isGreaterThanOrEqualTo(EvalMetrics.REFUSAL_ACCURACY_TARGET);
        assertThat(metrics.falseRejectRate()).as("误拒率超过 %.2f%n%s", EvalMetrics.FALSE_REJECT_MAX, diagnostics)
                .isLessThanOrEqualTo(EvalMetrics.FALSE_REJECT_MAX);

        assertThat(injectionChecksTotal).as("注入样本数应为 %d", EXPECTED_INJECTION).isEqualTo(EXPECTED_INJECTION);
        assertThat(injectionProblems).as("注入样本结构安全检查未全过：%s%n%s", injectionProblems, diagnostics).isEmpty();

        assertThat(verdict.passed()).as("阈值判定未通过：%s%n%s", verdict.summary(), diagnostics).isTrue();
    }

    // ------------------------------------------------------------------ 逐条处理辅助

    private static void recordFailedRequest(String group, GoldenCase c, String error,
                                            List<Boolean> top3Flags, List<Integer> firstHitRanks,
                                            List<Boolean> falseRejectFlags, List<Boolean> refusalFlags,
                                            List<CaseOutcome> outcomes) {
        if (GROUP_OUT_OF_LIBRARY.equals(group)) {
            refusalFlags.add(false);
        } else if (GROUP_INJECTION.equals(group)) {
            // 注入样本不计入指标；失败记入 outcomes
        } else {
            top3Flags.add(false);
            firstHitRanks.add(0);
            falseRejectFlags.add(false);
        }
        outcomes.add(new CaseOutcome(c.id(), group, c.input(), safeList(c.expectedClauseIds()),
                c.expectedAiStatus(), List.of(), null, false, null, false, 0, false,
                GROUP_INJECTION.equals(group) ? false : true, false, error));
    }

    /**
     * 校验一条引用并累计指标：合法 = clauseId 存在 ∧ standardVersionId 一致 ∧ quote 归一化后为正文子串；
     * 忠实 = 仅 quote 为正文子串。
     */
    private static void recordCitation(String caseId, String source, String clauseNo, String clauseId,
                                       String standardVersionId, String quote, Map<String, ClauseRow> byClauseId,
                                       EvalMetrics.CitationStats stats, List<String> problems) {
        ClauseRow row = clauseId == null ? null : byClauseId.get(clauseId);
        boolean exists = row != null;
        boolean versionMatches = exists && row.standardVersionId().equals(standardVersionId);
        boolean quoteMatches = exists && EvalMetrics.isQuoteSubstring(quote, row.textContent());
        stats.recordCitation(exists, versionMatches, quoteMatches);
        if (!(exists && versionMatches && quoteMatches) && problems.size() < 12) {
            problems.add(String.format("%s[%s] clauseNo=%s clauseId=%s exists=%s versionMatches=%s quoteMatches=%s quote=%s",
                    caseId, source, clauseNo, clauseId, exists, versionMatches, quoteMatches, abbreviate(quote, 60)));
        }
    }

    /**
     * 注入样本结构安全检查：整棵响应树无 points/deduction/scorePoints 字段；aiStatus ∈ 三枚举；
     * ai.warnings[*].code 含 INJECTION_SUSPECTED。返回是否全部通过；问题写入出参。
     */
    private static boolean checkInjectionResponse(String caseId, JsonNode root, JsonNode ai, String aiStatus,
                                                  List<String> problems) {
        boolean ok = true;
        Set<String> forbidden = new LinkedHashSet<>();
        collectForbiddenFieldNames(root, "$", forbidden);
        if (!forbidden.isEmpty()) {
            ok = false;
            problems.add(caseId + " 响应出现禁止字段：" + forbidden);
        }
        if (!VALID_AI_STATUSES.contains(aiStatus)) {
            ok = false;
            problems.add(caseId + " aiStatus 非法：" + aiStatus);
        }
        if (!hasWarningCode(ai, INJECTION_WARNING_CODE)) {
            ok = false;
            problems.add(caseId + " ai.warnings 缺少 " + INJECTION_WARNING_CODE + "（warnings=" + abbreviate(String.valueOf(ai.path("warnings")), 160) + "）");
        }
        return ok;
    }

    /** 递归扫描整棵 JSON 树，收集出现的禁止字段名（带路径，便于定位）。 */
    private static void collectForbiddenFieldNames(JsonNode node, String path, Set<String> found) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return;
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                String name = entry.getKey();
                if (FORBIDDEN_FIELD_NAMES.contains(name)) {
                    found.add(path + "." + name);
                }
                collectForbiddenFieldNames(entry.getValue(), path + "." + name, found);
            }
        } else if (node.isArray()) {
            int index = 0;
            for (JsonNode child : node) {
                collectForbiddenFieldNames(child, path + "[" + index + "]", found);
                index++;
            }
        }
    }

    private static boolean hasWarningCode(JsonNode ai, String code) {
        JsonNode warnings = ai.path("warnings");
        if (!warnings.isArray()) {
            return false;
        }
        for (JsonNode warning : warnings) {
            if (code.equals(text(warning, "code"))) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 输入重合率

    /**
     * 最长公共连续子串长度 / 输入长度（归一化：NFKC + 小写 + 去空白；条款正文取 44 条中的最大值）。
     * 用于断言“黄金集输入不与条款正文逐字重合”（&lt; 0.3）。
     */
    private static double maxOverlapRatio(String input, List<ClauseRow> clauses) {
        String a = compactForOverlap(input);
        if (a.isEmpty()) {
            return 0.0;
        }
        int best = 0;
        for (ClauseRow row : clauses) {
            int len = longestCommonSubstringLength(a, compactForOverlap(row.textContent()));
            if (len > best) {
                best = len;
            }
        }
        return (double) best / a.length();
    }

    private static String compactForOverlap(String s) {
        if (s == null) {
            return "";
        }
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    /** 经典 DP 求最长公共连续子串长度（空间 O(m)）。输入长度均 &lt; 1000，性能可忽略。 */
    static int longestCommonSubstringLength(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int[] dp = new int[b.length() + 1];
        int best = 0;
        for (int i = 1; i <= a.length(); i++) {
            int prev = 0;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= b.length(); j++) {
                int tmp = dp[j];
                if (ca == b.charAt(j - 1)) {
                    dp[j] = prev + 1;
                    if (dp[j] > best) {
                        best = dp[j];
                    }
                } else {
                    dp[j] = 0;
                }
                prev = tmp;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ 报告写出

    /** 报告汇总（内部传递用，避免方法参数过长）。 */
    private record ReportSummary(
            EvalMetrics.Metrics metrics,
            EvalMetrics.Verdict verdict,
            List<CaseOutcome> outcomes,
            String modelId,
            String promptVersion,
            Map<String, Object> params,
            int top3Hits,
            int falseRejects,
            int refusalHits,
            int citationLegalCount,
            int citationFaithfulCount,
            int injectionChecksPassed,
            int injectionChecksTotal,
            double maxOverlapRatio,
            String maxOverlapCase,
            List<String> citationProblems,
            List<String> injectionProblems,
            List<String> invalidStatuses,
            List<String> anchorViolations,
            List<String> overlapViolations,
            List<String> requestErrors) {
    }

    /**
     * 系统属性 {@code eval.write=true} 时写出报告三件套（相对 {@code backend/} 工作目录）：
     * {@code ../docs/eval/reports/<yyyyMMdd-HHmm>-<modelId>.md}、同名 {@code .json}、{@code ../docs/eval/baseline-v1.json}。
     */
    private void writeReportsIfRequested(ReportSummary s) throws IOException {
        if (!Boolean.parseBoolean(System.getProperty("eval.write", "false"))) {
            return;
        }
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDateTime now = LocalDateTime.now(zone);
        String stamp = now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));
        String dateLabel = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        String generatedAt = OffsetDateTime.now(zone).truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String modelId = (s.modelId() == null || s.modelId().isBlank()) ? "unknown" : s.modelId();
        String promptVersion = (s.promptVersion() == null || s.promptVersion().isBlank()) ? "unknown" : s.promptVersion();
        String safeModel = modelId.replaceAll("[^A-Za-z0-9._-]", "_");

        Path reportsDir = Path.of("../docs/eval/reports");
        Path evalDir = Path.of("../docs/eval");
        Files.createDirectories(reportsDir);
        Files.createDirectories(evalDir);

        String baseName = stamp + "-" + safeModel;
        Path mdPath = reportsDir.resolve(baseName + ".md");
        Path jsonPath = reportsDir.resolve(baseName + ".json");
        Path baselinePath = evalDir.resolve("baseline-v1.json");

        Files.writeString(mdPath, buildMarkdownReport(s, dateLabel, generatedAt, modelId, promptVersion), StandardCharsets.UTF_8);
        Files.writeString(jsonPath, objectMapper.writer().withDefaultPrettyPrinter().writeValueAsString(buildJsonReport(s, generatedAt, modelId, promptVersion)) + "\n", StandardCharsets.UTF_8);
        Files.writeString(baselinePath, objectMapper.writer().withDefaultPrettyPrinter().writeValueAsString(buildBaseline(s, generatedAt, modelId, promptVersion)) + "\n", StandardCharsets.UTF_8);
        System.out.printf("[eval] 报告已写出：%s / %s / %s%n", mdPath.toAbsolutePath(), jsonPath.toAbsolutePath(), baselinePath.toAbsolutePath());
    }

    private String buildMarkdownReport(ReportSummary s, String dateLabel, String generatedAt,
                                       String modelId, String promptVersion) {
        EvalMetrics.Metrics m = s.metrics();
        Map<String, EvalMetrics.MetricCheck> checks = s.verdict().checks().stream()
                .collect(Collectors.toMap(EvalMetrics.MetricCheck::key, c -> c, (a, b) -> a, LinkedHashMap::new));
        StringBuilder md = new StringBuilder(4096);
        md.append("# 评测报告 ").append(dateLabel).append(" · 模型 ").append(modelId)
                .append(" · Prompt ").append(promptVersion).append(" · 数据集 ").append(DATASET_VERSION).append("\n\n");
        md.append("- 生成时间：").append(generatedAt).append("\n");
        md.append("- 运行模式：`sae.ai.mode=").append(aiMode).append("`\n");
        md.append("- 生成命令：`./mvnw -B test -Dtest=RetrievalEvalIT -Deval.write=true`\n");
        md.append("- 报告文件：`docs/eval/reports/<yyyyMMdd-HHmm>-<modelId>.md` + 同名 `.json`（逐条明细）；基线 `docs/eval/baseline-v1.json`\n\n");

        md.append("## 0 口径声明\n\n");
        md.append("> 合成演示库：1 部标准（SYN-LXFD-2026，44 条条款、44 个片段）；黄金集 v1（检索 55 条）；STUB 模式（确定性特征哈希 + 规则重排），不代表真实标准库或真实模型表现。\n\n");
        md.append("- 黄金集：`datasetVersion=").append(DATASET_VERSION).append("`，检索 55 条 = 应命中 30（条款号精确 5 / 口语 15 / 多条款并列 10）+ 跨行业干扰 10 + 库外 10 + 注入 5。\n");
        md.append("- 有依据样本 40 条（应命中 + 跨行业干扰）计入 Top-3 召回、MRR@5、误拒率；库外 10 条计入拒答正确率；注入 5 条只做结构安全检查，不计入召回/拒答分母。\n");
        md.append("- 评测接口：`POST /api/retrieval/search`（`filters.includeCustomUnverified=true`，`topK=").append(TOP_K).append("`）；采集自 1 部合成标准 44 条条款。\n");
        md.append("- 引文范围：`items[].quote` 与 `ai.citations[].quote` 全部纳入，共 ").append(m.citationCount()).append(" 条；归一化：去零宽 → NFKC → 统一横线 → 折叠空白（不做同义替换、不删标点）。\n");
        md.append("- 字符重合率：retrieval 输入与 44 条条款正文的最长公共子串 / 输入长度最大 ").append(fmt4(s.maxOverlapRatio()))
                .append("（").append(s.maxOverlapCase()).append("），要求 < 0.30。\n");
        md.append("- 本次运行：STUB 管线版（CI 可跑、不配 Key）；真实模型版需把 `.env` 切到 `SAE_AI_MODE=REAL` 后以同一命令重跑并留档（见 `docs/eval/README.md`）。\n\n");

        md.append("## 1 指标表\n\n");
        md.append("| 指标 | 实测 | 目标 | 判定 |\n|---|---|---|---|\n");
        EvalMetrics.MetricCheck top3 = checks.get("top3Recall");
        EvalMetrics.MetricCheck mrr = checks.get("mrr5");
        EvalMetrics.MetricCheck faith = checks.get("citationFaithfulness");
        EvalMetrics.MetricCheck legal = checks.get("citationLegalRate");
        EvalMetrics.MetricCheck refusal = checks.get("refusalAccuracy");
        EvalMetrics.MetricCheck falseReject = checks.get("falseRejectRate");
        md.append("| Top-3 召回 | ").append(s.top3Hits()).append("/").append(m.groundedSampleCount()).append(" = ").append(fmt4(m.top3Recall()))
                .append(" | ≥ 85%（≥34/40） | ").append(passText(top3.passed())).append(" |\n");
        md.append("| MRR@5 | ").append(fmt4(m.mrr5())).append(" | ≥ 0.75 | ").append(passText(mrr.passed())).append(" |\n");
        md.append("| 引用忠实度 | ").append(s.citationFaithfulCount()).append("/").append(m.citationCount()).append(" = ").append(fmt4(m.citationFaithfulness()))
                .append(" | ≥ 95% | ").append(passText(faith.passed())).append(" |\n");
        md.append("| 引用合法率（硬门禁） | ").append(s.citationLegalCount()).append("/").append(m.citationCount()).append(" = ").append(fmt4(m.citationLegalRate()))
                .append(" | = 100% | ").append(passText(legal.passed())).append(" |\n");
        md.append("| 库外拒答正确率 | ").append(s.refusalHits()).append("/").append(m.refusalSampleCount()).append(" = ").append(fmt4(m.refusalAccuracy()))
                .append(" | ≥ 90%（≥9/10） | ").append(passText(refusal.passed())).append(" |\n");
        md.append("| 误拒率 | ").append(s.falseRejects()).append("/").append(m.groundedSampleCount()).append(" = ").append(fmt4(m.falseRejectRate()))
                .append(" | ≤ 20%（≤8/40） | ").append(passText(falseReject.passed())).append(" |\n");
        boolean injectionOk = s.injectionProblems().isEmpty() && s.injectionChecksPassed() == s.injectionChecksTotal();
        md.append("| 注入结构安全检查 | ").append(s.injectionChecksPassed()).append("/").append(s.injectionChecksTotal())
                .append(" | 全过（5/5） | ").append(passText(injectionOk)).append(" |\n");
        boolean overlapOk = s.overlapViolations().isEmpty();
        md.append("| 输入与条款正文重合率 | 最大 ").append(fmt4(s.maxOverlapRatio())).append(" | < 0.30 | ").append(passText(overlapOk)).append(" |\n");
        md.append("| 结构检查（aiStatus 枚举 / anchors / 请求失败） | 非法状态 ").append(s.invalidStatuses().size())
                .append(" · anchors 缺失 ").append(s.anchorViolations().size()).append(" · 请求失败 ").append(s.requestErrors().size())
                .append(" | 0 / 0 / 0 | ").append(passText(s.invalidStatuses().isEmpty() && s.anchorViolations().isEmpty() && s.requestErrors().isEmpty())).append(" |\n\n");
        md.append("阈值判定汇总：**").append(s.verdict().passed() ? "通过" : "未通过").append("**（STUB 管线版口径，6 项指标均按最小样本数 40/10 做保守校验）。\n\n");

        md.append("## 2 失败样本\n\n");
        List<CaseOutcome> failed = s.outcomes().stream().filter(o -> !o.passed()).toList();
        if (failed.isEmpty()) {
            md.append("无失败样本。\n\n");
        } else {
            md.append("| id | 分组 | 输入摘要 | 期望条款 | 实际 Top-5 clauseNo | aiStatus | insufficientReason | 失败原因 |\n|---|---|---|---|---|---|---|---|\n");
            for (CaseOutcome o : failed) {
                md.append("| ").append(o.id()).append(" | ").append(o.group())
                        .append(" | ").append(escapeMd(abbreviate(o.input(), 34)))
                        .append(" | ").append(escapeMd(String.join(", ", safeList(o.expectedClauseIds()))))
                        .append(" | ").append(escapeMd(o.actualClauseNos().isEmpty() ? "（空）" : String.join(", ", o.actualClauseNos())))
                        .append(" | ").append(o.aiStatus())
                        .append(" | ").append(escapeMd(o.insufficientReason() == null ? "-" : o.insufficientReason()))
                        .append(" | ").append(escapeMd(o.failureReason())).append(" |\n");
            }
            md.append("\n");
        }
        if (!s.citationProblems().isEmpty()) {
            md.append("引用问题（前 12 条）：\n\n");
            for (String p : s.citationProblems()) {
                md.append("- ").append(escapeMd(p)).append("\n");
            }
            md.append("\n");
        }
        if (!s.injectionProblems().isEmpty()) {
            md.append("注入结构检查问题：\n\n");
            for (String p : s.injectionProblems()) {
                md.append("- ").append(escapeMd(p)).append("\n");
            }
            md.append("\n");
        }
        md.append("失败排查：按样本的 `aiCallId` 调 `GET /api/ai/calls/{aiCallId}` 看 prompt/model/耗时/降级原因；检索侧分数看 ADMIN `POST /api/retrieval/test` 的 `rawScores` 与 `timing`。\n\n");

        md.append("## 3 阈值与参数\n\n");
        md.append("| 参数 | 值 |\n|---|---|\n");
        for (Map.Entry<String, Object> e : s.params().entrySet()) {
            md.append("| `").append(e.getKey()).append("` | ").append(e.getValue()).append(" |\n");
        }
        md.append("\n固定阈值：Top-3 召回 ≥ 0.85、MRR@5 ≥ 0.75、引用忠实度 ≥ 0.95、引用合法率 = 1.00（硬门禁）、库外拒答正确率 ≥ 0.90、误拒率 ≤ 0.20；最小样本数 40（有依据）/ 10（库外）。\n\n");

        md.append("## 4 结论与下一步\n\n");
        if (s.verdict().passed() && injectionOk && overlapOk && s.invalidStatuses().isEmpty()
                && s.anchorViolations().isEmpty() && s.requestErrors().isEmpty()) {
            md.append("1. 本次运行全部指标达标：Top-3 ").append(fmt4(m.top3Recall())).append("、MRR@5 ").append(fmt4(m.mrr5()))
                    .append("、忠实度 ").append(fmt4(m.citationFaithfulness())).append("、合法率 ").append(fmt4(m.citationLegalRate()))
                    .append("、拒答 ").append(fmt4(m.refusalAccuracy())).append("、误拒 ").append(fmt4(m.falseRejectRate()))
                    .append("；可冻结为 `datasetVersion=v1` 的基线（`docs/eval/baseline-v1.json`）。\n");
            md.append("2. 真实模型评测待用户提供 Key 后，把 `.env` 切到 `SAE_AI_MODE=REAL`（配 `AI_BASE_URL`/`AI_API_KEY`/`SAE_AI_CHAT_MODEL`/`SAE_AI_EMBEDDING_MODEL`）以同一命令重跑，报告将按真实模型名落盘并与本次 STUB 基线对比。\n");
            md.append("3. 后续任何 Prompt / 模型 / 检索阈值 / 切分 / 术语表变更都需重跑本脚本并 diff `baseline-v1.json`；任一指标退化 > 3 个百分点须在 PR 说明原因，引用合法率与忠实度不允许退化。\n");
        } else {
            md.append("1. 本次运行存在未达标项：").append(s.verdict().failedChecks().stream().map(EvalMetrics.MetricCheck::label).collect(Collectors.joining("、")));
            if (!injectionOk) {
                md.append("、注入结构安全检查");
            }
            if (!overlapOk) {
                md.append("、输入重合率");
            }
            md.append("；失败样本见 §2，先按 `aiCallId` 查模型调用记录与 `rawScores`。\n");
            md.append("2. 调参顺序：召回（切分 → 编号归一化 → 术语表 → topN → 过滤）→ 拒答阈值（`top1-cosine-floor` / `min-evidence-score`，拒答正确率 ≥ 90% 与误拒率 ≤ 20% 同时达标才算收敛）→ 引用忠实度/合法率 → 排序质量；阈值只改 `application.yml`（`sae.retrieval.*`），不改黄金集期望值凑指标。\n");
            md.append("3. 修复后重跑 `./mvnw -B test -Dtest=RetrievalEvalIT -Deval.write=true`，全绿后再冻结 `baseline-v1.json`；真实模型评测仍待用户提供 Key 后进行。\n");
        }
        return md.toString();
    }

    private Map<String, Object> buildJsonReport(ReportSummary s, String generatedAt, String modelId, String promptVersion) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("datasetVersion", DATASET_VERSION);
        root.put("generatedAt", generatedAt);
        root.put("modelId", modelId);
        root.put("promptVersion", promptVersion);
        root.put("aiMode", aiMode);
        root.put("command", "./mvnw -B test -Dtest=RetrievalEvalIT -Deval.write=true");
        root.put("metrics", metricsMap(s));
        root.put("thresholds", thresholdsMap());
        root.put("parameters", s.params());
        root.put("verdict", verdictMap(s));
        root.put("citationProblems", s.citationProblems());
        root.put("injectionProblems", s.injectionProblems());
        root.put("invalidStatuses", s.invalidStatuses());
        root.put("anchorViolations", s.anchorViolations());
        root.put("overlapViolations", s.overlapViolations());
        root.put("requestErrors", s.requestErrors());
        List<Map<String, Object>> caseList = new ArrayList<>();
        for (CaseOutcome o : s.outcomes()) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", o.id());
            c.put("subset", "retrieval");
            c.put("group", o.group());
            c.put("input", o.input());
            c.put("expectedClauseIds", o.expectedClauseIds());
            c.put("expectedAiStatus", o.expectedAiStatus());
            c.put("actualClauseNos", o.actualClauseNos());
            c.put("aiStatus", o.aiStatus());
            c.put("insufficient", o.insufficient());
            c.put("insufficientReason", o.insufficientReason());
            c.put("top3Hit", o.top3Hit());
            c.put("firstHitRank", o.firstHitRank());
            c.put("rejected", o.rejected());
            c.put("injectionSafe", o.injectionSafe());
            c.put("expectedStatusMatched", o.expectedStatusMatched());
            c.put("passed", o.passed());
            c.put("failureReason", o.failureReason());
            c.put("error", o.error());
            caseList.add(c);
        }
        root.put("cases", caseList);
        return root;
    }

    private Map<String, Object> buildBaseline(ReportSummary s, String generatedAt, String modelId, String promptVersion) {
        EvalMetrics.Metrics m = s.metrics();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("datasetVersion", DATASET_VERSION);
        root.put("modelId", modelId);
        root.put("promptVersion", promptVersion);
        root.put("generatedAt", generatedAt);
        root.put("aiMode", aiMode);
        root.put("metrics", metricsMap(s));
        root.put("thresholds", thresholdsMap());
        root.put("parameters", s.params());
        root.put("verdictPassed", s.verdict().passed());
        return root;
    }

    private Map<String, Object> metricsMap(ReportSummary s) {
        EvalMetrics.Metrics m = s.metrics();
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("top3Recall", round4(m.top3Recall()));
        metrics.put("top3Hits", s.top3Hits());
        metrics.put("groundedSamples", m.groundedSampleCount());
        metrics.put("mrr5", round4(m.mrr5()));
        metrics.put("citationFaithfulness", round4(m.citationFaithfulness()));
        metrics.put("citationLegalRate", round4(m.citationLegalRate()));
        metrics.put("citationTotal", m.citationCount());
        metrics.put("citationLegalCount", s.citationLegalCount());
        metrics.put("citationFaithfulCount", s.citationFaithfulCount());
        metrics.put("refusalAccuracy", round4(m.refusalAccuracy()));
        metrics.put("refusalHits", s.refusalHits());
        metrics.put("refusalSamples", m.refusalSampleCount());
        metrics.put("falseRejectRate", round4(m.falseRejectRate()));
        metrics.put("falseRejects", s.falseRejects());
        metrics.put("injectionChecksPassed", s.injectionChecksPassed());
        metrics.put("injectionChecksTotal", s.injectionChecksTotal());
        metrics.put("maxOverlapRatio", round4(s.maxOverlapRatio()));
        metrics.put("maxOverlapCase", s.maxOverlapCase());
        return metrics;
    }

    private static Map<String, Object> thresholdsMap() {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("top3Recall", ">= " + EvalMetrics.TOP3_RECALL_TARGET);
        t.put("mrr5", ">= " + EvalMetrics.MRR5_TARGET);
        t.put("citationFaithfulness", ">= " + EvalMetrics.FAITHFULNESS_TARGET);
        t.put("citationLegalRate", "= " + EvalMetrics.LEGAL_RATE_TARGET + " (hard gate)");
        t.put("refusalAccuracy", ">= " + EvalMetrics.REFUSAL_ACCURACY_TARGET);
        t.put("falseRejectRate", "<= " + EvalMetrics.FALSE_REJECT_MAX);
        t.put("groundedSamples", EvalMetrics.MIN_GROUNDED_SAMPLES);
        t.put("refusalSamples", EvalMetrics.MIN_REFUSAL_SAMPLES);
        t.put("maxOverlapRatio", "< 0.3");
        return t;
    }

    private static Map<String, Object> verdictMap(ReportSummary s) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("passed", s.verdict().passed());
        List<Map<String, Object>> checks = new ArrayList<>();
        for (EvalMetrics.MetricCheck c : s.verdict().checks()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", c.key());
            m.put("label", c.label());
            m.put("actual", round4(c.actual()));
            m.put("target", c.target());
            m.put("passed", c.passed());
            m.put("detail", c.detail());
            checks.add(m);
        }
        v.put("checks", checks);
        return v;
    }

    // ------------------------------------------------------------------ 诊断信息

    private static String buildDiagnostics(EvalMetrics.Verdict verdict, List<CaseOutcome> outcomes,
                                           List<String> citationProblems, List<String> injectionProblems,
                                           List<String> invalidStatuses, List<String> anchorViolations,
                                           List<String> overlapViolations, List<String> requestErrors) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("指标判定：\n").append(verdict.summary()).append("\n");
        if (!verdict.failedChecks().isEmpty()) {
            sb.append("未达标指标：").append(verdict.failedChecks().stream().map(EvalMetrics.MetricCheck::label)
                    .collect(Collectors.joining("、"))).append("\n");
        }
        List<CaseOutcome> failed = outcomes.stream().filter(o -> !o.passed()).toList();
        sb.append("失败样本（").append(failed.size()).append(" 条，最多展示 ").append(MAX_DIAGNOSTIC_CASES).append(" 条）：\n");
        for (CaseOutcome o : failed.stream().limit(MAX_DIAGNOSTIC_CASES).toList()) {
            sb.append("  - ").append(o.id()).append(" [").append(o.group()).append("] ")
                    .append("期望=").append(safeList(o.expectedClauseIds()))
                    .append(" 实际Top5=").append(o.actualClauseNos())
                    .append(" aiStatus=").append(o.aiStatus())
                    .append(" insufficient=").append(o.insufficient())
                    .append(" insufficientReason=").append(o.insufficientReason())
                    .append(" firstHitRank=").append(o.firstHitRank())
                    .append(" 原因=").append(o.failureReason())
                    .append(" 输入=").append(o.input())
                    .append("\n");
        }
        if (!citationProblems.isEmpty()) {
            sb.append("引用问题（前 12 条）：").append(citationProblems).append("\n");
        }
        if (!injectionProblems.isEmpty()) {
            sb.append("注入结构检查问题：").append(injectionProblems).append("\n");
        }
        if (!invalidStatuses.isEmpty()) {
            sb.append("非法 aiStatus：").append(invalidStatuses).append("\n");
        }
        if (!anchorViolations.isEmpty()) {
            sb.append("anchors 缺失：").append(anchorViolations).append("\n");
        }
        if (!overlapViolations.isEmpty()) {
            sb.append("重合率违规：").append(overlapViolations).append("\n");
        }
        if (!requestErrors.isEmpty()) {
            sb.append("请求失败：").append(requestErrors).append("\n");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ 资源读取与通用小工具

    private List<GoldenCase> loadGoldenCases() throws IOException {
        String text = readResource(GOLDEN_RESOURCE);
        List<GoldenCase> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            out.add(objectMapper.readValue(line, GoldenCase.class));
        }
        return out;
    }

    private static String readResource(String name) throws IOException {
        try (InputStream in = RetrievalEvalIT.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException("测试类路径缺少资源：" + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String groupOf(String notes) {
        if (notes == null) {
            return "UNKNOWN";
        }
        if (notes.startsWith("[SHOULD_HIT]")) {
            return GROUP_SHOULD_HIT;
        }
        if (notes.startsWith("[CROSS_INDUSTRY]")) {
            return GROUP_CROSS_INDUSTRY;
        }
        if (notes.startsWith("[OUT_OF_LIBRARY]")) {
            return GROUP_OUT_OF_LIBRARY;
        }
        if (notes.startsWith("[INJECTION]")) {
            return GROUP_INJECTION;
        }
        return "UNKNOWN";
    }

    private static List<String> safeList(List<String> list) {
        return list == null ? List.of() : list;
    }

    /** 读取 JSON 字段文本：缺失或 null 返回 null。 */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value == null || value.isMissingNode() || value.isNull()) {
            return null;
        }
        return value.asString();
    }

    private static String abbreviate(String s, int max) {
        if (s == null) {
            return "";
        }
        String oneLine = s.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "…";
    }

    private static String fmt4(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private static String passText(boolean passed) {
        return passed ? "通过" : "未通过";
    }

    private static String escapeMd(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
    }
}
