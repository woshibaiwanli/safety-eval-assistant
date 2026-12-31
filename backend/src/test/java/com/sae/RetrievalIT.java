package com.sae;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.sae.retrieval.support.RetrievalItBase;
import com.sae.retrieval.support.RetrievalTestAiConfig;
import com.sae.support.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/**
 * 检索与 F1 问题匹配集成测试（契约 §3.7 的 1–10 条）：演示数据导入 + KB_INDEX 自动索引 → 状态 → 混合检索 →
 * 条款号精确 Top1 → 库外拒答（recordSkipped 留痕）→ 过滤与入参校验 → 权限 → /test rawScores 与 timing →
 * 停用后不可搜 / includeHistory 可搜 → retrieval_log 落库字段 → ai_call_log 的 EMBED_DOC/EMBED_QUERY/F1_MATCH 记录。
 *
 * <p>AiGateway 用测试假实现 {@link RetrievalTestAiConfig}（合并 ai 模块后可用 -Dsae.test.fake-ai=false 切真实 Stub）；
 * 阈值用 {@link RetrievalItBase} 的 0.35 覆盖（原因见基类注释）。</p>
 */
@Import(RetrievalTestAiConfig.class)
class RetrievalIT extends RetrievalItBase {

    private static Map<String, Object> body(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> itemByClauseNo(List<Map<String, Object>> items, String clauseNo) {
        return items.stream().filter(i -> clauseNo.equals(i.get("clauseNo"))).findFirst()
                .orElseThrow(() -> new AssertionError("items 中缺少条款 " + clauseNo));
    }

    // ================================================================== 1. 导入 + 自动索引 + 状态

    @Test
    void demoImportAutoSubmitsKbIndexJobAndStatusShows44IndexedChunks() throws Exception {
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        // 演示导入后自动产生 KB_INDEX 任务（versionId=演示版本），等待成功
        admin.get("/api/jobs?type=KB_INDEX&pageSize=1");
        assertThat((Integer) admin.json("$.total")).isGreaterThanOrEqualTo(1);
        String jobId = admin.json("$.items[0].jobId");
        assertThat((String) admin.json("$.items[0].type")).isEqualTo("KB_INDEX");
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("SUCCEEDED");
        assertThat((String) admin.json("$.result.modelId")).isEqualTo("stub-embed-v1");
        assertThat((Integer) admin.json("$.result.versions")).isEqualTo(1);
        assertThat((Integer) admin.json("$.result.chunks")).isEqualTo(44);
        assertThat((Integer) admin.json("$.progressDone")).isEqualTo(44);
        assertThat((Integer) admin.json("$.progressTotal")).isEqualTo(44);

        // 状态：indexedChunks == 44，模型/模式/范围统计/术语表
        admin.get("/api/retrieval/status");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.aiMode")).isEqualTo("STUB");
        assertThat((String) admin.json("$.embeddingModelId")).isEqualTo("stub-embed-v1");
        assertThat((String) admin.json("$.chatModelId")).isEqualTo("stub-chat-v0");
        assertThat((Integer) admin.json("$.documents")).isEqualTo(1);
        assertThat((Integer) admin.json("$.versions")).isEqualTo(1);
        assertThat((Integer) admin.json("$.clauses")).isEqualTo(44);
        assertThat((Integer) admin.json("$.chunks")).isEqualTo(44);
        assertThat((Integer) admin.json("$.indexedChunks")).isEqualTo(44);
        assertThat((Integer) admin.json("$.glossaryTerms")).isEqualTo(12);

        // 落库：44 条 active 向量（stub-embed-v1），版本回写 embedding_model_id / index_version / chunk_count
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding WHERE is_active AND embedding_model_id = 'stub-embed-v1'"))
                .isEqualTo(44);
        Map<String, Object> version = jdbcTemplate.queryForMap(
                "SELECT embedding_model_id, index_version, chunk_count FROM standard_version");
        assertThat(version.get("embedding_model_id")).isEqualTo("stub-embed-v1");
        assertThat((String) version.get("index_version")).startsWith("kb-");
        assertThat(version.get("chunk_count")).isEqualTo(44);
        // 索引任务留痕：EMBED_DOC（44 条按 32 一批 → 2 次调用）
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'EMBED_DOC' AND status = 'SUCCEEDED'"))
                .isGreaterThanOrEqualTo(2);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'EMBED_DOC' AND ref_type = 'KB_VERSION' AND ref_id = ?",
                String.valueOf(jdbcTemplate.queryForObject("SELECT id FROM standard_version", Long.class)))).isGreaterThanOrEqualTo(2);
    }

    // ================================================================== 2. 灭火器问题：生成草稿 + 可回链

    @Test
    void fireQueryReturnsGeneratedDraftWithTraceableItems() throws Exception {
        TestApi admin = admin();
        String vid = importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat(assessor.response().getContentType()).contains("application/json");

        // AI 信封
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat((String) assessor.json("$.ai.purpose")).isEqualTo("F1_MATCH");
        assertThat((String) assessor.json("$.ai.promptVersion")).isEqualTo("f1-match@v1");
        assertThat((String) assessor.json("$.ai.modelId")).isEqualTo("stub-chat-v0");
        assertThat((String) assessor.json("$.ai.aiCallId")).isNotBlank();
        assertThat((String) assessor.json("$.ai.confidence")).isEqualTo("HIGH");
        assertThat((String) assessor.json("$.ai.generatedAt")).contains("+08:00");
        assertThat((Boolean) assessor.json("$.ai.degraded")).isFalse();
        assertThat((Object) assessor.json("$.ai.degradeReason")).isNull();
        assertThat((List<Object>) assessor.json("$.ai.missingFields")).isEmpty();
        assertThat((List<Object>) assessor.json("$.ai.suggestedActions")).isEmpty();

        // 顶层
        assertThat((String) assessor.json("$.query")).isEqualTo(FIRE_QUERY);
        assertThat((Boolean) assessor.json("$.insufficientEvidence")).isFalse();
        assertThat((Object) assessor.json("$.insufficientReason")).isNull();
        assertThat((Boolean) assessor.json("$.degraded")).isFalse();
        assertThat((Object) assessor.json("$.degradeReason")).isNull();
        assertThat((Object) assessor.json("$.rawScores")).isNull();
        assertThat((String) assessor.json("$.retrievalLogId")).isNotBlank();
        assertThat((Double) assessor.json("$.threshold")).isEqualTo(0.35);
        assertThat((Double) assessor.json("$.topScore")).isEqualTo((Double) assessor.json("$.evidenceScore"));
        assertThat((Double) assessor.json("$.topScore")).isGreaterThan(0.35);
        assertThat((Double) assessor.json("$.top1Cosine")).isGreaterThan(0.0);
        assertThat((Integer) assessor.json("$.keywordHitCount")).isGreaterThanOrEqualTo(2);
        assertThat((Integer) assessor.json("$.tookMs")).isGreaterThanOrEqualTo(0);

        // 已检索范围与扩展词
        assertThat((Integer) assessor.json("$.searchScope.documents")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.searchScope.versions")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.searchScope.clauses")).isEqualTo(44);
        assertThat((Integer) assessor.json("$.searchScope.chunks")).isEqualTo(44);
        assertThat((Integer) assessor.json("$.searchScope.indexedChunks")).isEqualTo(44);
        assertThat((List<String>) assessor.json("$.expandedTerms")).contains("灭火器材", "消防器材");

        // 候选：TOP3 含灭火器条款（契约 §3.7：TOP1 或 TOP3 含 SYN-LXFD-04-001；RRF 下关键词通道 trgm 粗排
        // 把“动火作业管理（04-005，正文也提到灭火器）”排第 1，故不硬断言 TOP1，只要求 TOP3 命中且带 STRONG）
        List<String> clauseNos = assessor.json("$.items[*].clauseNo");
        assertThat(clauseNos).isNotEmpty();
        assertThat(clauseNos.subList(0, Math.min(3, clauseNos.size()))).contains("SYN-LXFD-04-001");
        assertThat(clauseNos).hasSize(5);

        // 候选字段完整（逐项）
        List<Map<String, Object>> items = assessor.json("$.items");
        for (Map<String, Object> item : items) {
            assertThat(item).containsKeys("clauseId", "standardVersionId", "documentId", "standardNo", "standardName",
                    "versionLabel", "clauseNo", "title", "clauseLevel", "mandatory", "effectStatus",
                    "isCustomUnverified", "industryCode", "domainTags", "anchors", "quote", "chunkId", "score",
                    "scoreBreakdown", "source", "relevance", "confidence", "matchReason", "linkedRules");
            assertThat(item.get("clauseId")).isInstanceOf(String.class);
            assertThat(item.get("chunkId")).isInstanceOf(String.class);
            assertThat((String) item.get("source")).isIn("KEYWORD", "VECTOR", "BOTH");
            assertThat((String) item.get("relevance")).isIn("STRONG", "WEAK");
            assertThat((String) item.get("confidence")).isIn("HIGH", "MEDIUM", "LOW");
            assertThat((String) item.get("matchReason")).isNotBlank();
            assertThat((List<?>) item.get("anchors")).isNotEmpty();
            assertThat((String) item.get("standardNo")).isEqualTo("SYN-LXFD-2026");
            assertThat((String) item.get("standardVersionId")).isEqualTo(vid);
            assertThat((String) item.get("effectStatus")).isEqualTo("EFFECTIVE");
            assertThat((Boolean) item.get("isCustomUnverified")).isTrue();
        }
        // 前 5 条都是 STRONG（fake 与真实 Stub 的 StubRerankPolicy 同口径）；STRONG 里仅命中 1 词且 rrfRank<=3 的候选
        // confidence 为 MEDIUM（策略如此），其余为 HIGH；不应出现 LOW
        assertThat((List<String>) assessor.json("$.items[*].relevance")).containsOnly("STRONG");
        assertThat((List<String>) assessor.json("$.items[*].confidence")).doesNotContain("LOW").contains("HIGH");

        // 灭火器条款（04-001）详情
        Map<String, Object> fire = itemByClauseNo(items, "SYN-LXFD-04-001");
        assertThat((String) fire.get("title")).isEqualTo("风机机舱灭火器配置与检查");
        assertThat((String) fire.get("mandatory")).isEqualTo("MANDATORY");
        assertThat((String) fire.get("industryCode")).isEqualTo("WIND_POWER");
        assertThat((List<String>) fire.get("domainTags")).containsExactly("消防与应急");
        assertThat((Integer) fire.get("clauseLevel")).isEqualTo(1);
        assertThat((String) fire.get("relevance")).isEqualTo("STRONG");
        assertThat((String) fire.get("confidence")).isEqualTo("HIGH");
        assertThat((String) fire.get("matchReason")).startsWith("命中关键词：").contains("灭火器");

        // quote 为条款原文（不截断）
        String clauseText = jdbcTemplate.queryForObject(
                "SELECT text_content FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-001' AND deleted_at IS NULL",
                String.class);
        assertThat((String) fire.get("quote")).isEqualTo(clauseText);

        // 分数拆解：04-001 关键词通道第 2（按命中查询词数粗排）、向量通道命中、命中 8 个去重词
        Map<String, Object> breakdown = (Map<String, Object>) fire.get("scoreBreakdown");
        assertThat(breakdown).containsKeys("rrf", "keywordRank", "vectorRank", "keywordHits", "matchedTerms",
                "cosine", "clauseEvidence");
        assertThat((Integer) breakdown.get("keywordHits")).isEqualTo(8);
        assertThat((List<String>) breakdown.get("matchedTerms"))
                .contains("灭火器", "风机", "机舱", "灭火", "火器", "压力", "检查");
        assertThat((Integer) breakdown.get("keywordRank")).isEqualTo(2);
        assertThat((Integer) breakdown.get("vectorRank")).isGreaterThanOrEqualTo(1);
        assertThat((Double) breakdown.get("cosine")).isGreaterThan(0.0);
        assertThat((Double) breakdown.get("rrf")).isEqualTo((Double) fire.get("score"));
        double expectedEvidence = Math.round((0.6 * Math.max(0.0, (Double) breakdown.get("cosine"))
                + 0.4 * Math.min(((Integer) breakdown.get("keywordHits")) / 2.0, 1.0)) * 10000.0) / 10000.0;
        assertThat((Double) breakdown.get("clauseEvidence")).isCloseTo(expectedEvidence, within(1e-4));
        assertThat((String) fire.get("source")).isEqualTo("BOTH");

        // 关联规则：04-001 → R-FIRE-001（固定分 1 分/项，单条上限 2 分）
        List<Map<String, Object>> linkedRules = (List<Map<String, Object>>) fire.get("linkedRules");
        assertThat(linkedRules).hasSize(1);
        assertThat((String) linkedRules.get(0).get("ruleCode")).isEqualTo("R-FIRE-001");
        assertThat((String) linkedRules.get(0).get("summary")).isEqualTo("固定分 1 分/项，单条上限 2 分");
        assertThat((String) linkedRules.get(0).get("ruleId")).isNotBlank();
        assertThat((Integer) linkedRules.get(0).get("ruleVersion")).isEqualTo(1);
        assertThat((String) linkedRules.get(0).get("level")).isEqualTo("GENERAL");
        // 其它条款（无关联规则）linkedRules 为空数组而非 null
        for (Map<String, Object> item : items) {
            if (!"SYN-LXFD-04-001".equals(item.get("clauseNo"))) {
                assertThat((List<?>) item.get("linkedRules")).isNotNull();
            }
        }

        // citations 与 items 一一对齐，quote ⊆ 条款正文
        List<Map<String, Object>> citations = assessor.json("$.ai.citations");
        assertThat(citations).hasSize(items.size());
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> item = items.get(i);
            Map<String, Object> citation = citations.get(i);
            assertThat(citation.get("clauseId")).isEqualTo(item.get("clauseId"));
            assertThat(citation.get("standardVersionId")).isEqualTo(item.get("standardVersionId"));
            assertThat(citation.get("standardNo")).isEqualTo(item.get("standardNo"));
            assertThat(citation.get("clauseNo")).isEqualTo(item.get("clauseNo"));
            assertThat(citation.get("version")).isEqualTo(item.get("versionLabel"));
            assertThat(citation.get("quote")).isEqualTo(item.get("quote"));
            assertThat(citation.get("statusAtCitation")).isEqualTo("EFFECTIVE");
            assertThat(citation.get("currentStatus")).isEqualTo("EFFECTIVE");
            String text = jdbcTemplate.queryForObject("SELECT text_content FROM kb_clause WHERE id = ?", String.class,
                    Long.parseLong((String) item.get("clauseId")));
            assertThat(text).contains((String) citation.get("quote"));
        }
        assertThat((List<?>) citations.get(0).get("anchors")).isNotEmpty();

        // 告警：自定义标准未核验（无 DEGRADED / LOW_CONFIDENCE）
        List<String> warningCodes = assessor.json("$.ai.warnings[*].code");
        assertThat(warningCodes).contains("CUSTOM_UNVERIFIED");
        assertThat(warningCodes).doesNotContain("DEGRADED", "LOW_CONFIDENCE", "INJECTION_SUSPECTED");

        // 耗时分解
        Map<String, Object> timing = assessor.json("$.timing");
        assertThat((Integer) timing.get("totalMs")).isEqualTo((Integer) assessor.json("$.tookMs"));
        assertThat((Integer) timing.get("normalizeMs")).isGreaterThanOrEqualTo(0);
        assertThat((Integer) timing.get("keywordMs")).isGreaterThanOrEqualTo(0);
        assertThat((Integer) timing.get("vectorMs")).isGreaterThanOrEqualTo(0);
        assertThat((Integer) timing.get("rerankMs")).isGreaterThanOrEqualTo(0);

        // 检索日志存在且 ai_call_id 指向 F1_MATCH 调用记录
        long logId = Long.parseLong((String) assessor.json("$.retrievalLogId"));
        assertThat(count("SELECT count(*) FROM retrieval_log WHERE id = ? AND ai_status = 'GENERATED_DRAFT' "
                + "AND insufficient = false AND degraded = false AND ai_call_id = ?::uuid", logId,
                (String) assessor.json("$.ai.aiCallId"))).isEqualTo(1);
    }

    // ================================================================== 3. 条款号精确查询

    @Test
    void clauseNumberQueryRanksExactClauseFirst() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/search", Map.of("query", "SYN-LXFD-04-001 这条讲的是什么要求？"));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        List<String> clauseNos = assessor.json("$.items[*].clauseNo");
        assertThat(clauseNos).isNotEmpty();
        assertThat(clauseNos.get(0)).isEqualTo("SYN-LXFD-04-001");
        assertThat((String) assessor.json("$.items[0].relevance")).isEqualTo("STRONG");
        assertThat((String) assessor.json("$.items[0].confidence")).isEqualTo("HIGH");
        // 精确条款号命中按 2 个命中计（契约补充）：matchedTerms 仍只列一次，keywordHits = 1 + 1 = 2
        assertThat((List<String>) assessor.json("$.items[0].scoreBreakdown.matchedTerms"))
                .containsExactly("syn-lxfd-04-001");
        assertThat((Integer) assessor.json("$.items[0].scoreBreakdown.keywordHits")).isEqualTo(2);
        assertThat((Integer) assessor.json("$.keywordHitCount")).isEqualTo(2);
        // 证据分 = 0.6*cosine + 0.4（关键词项拿满）≥ 阈值
        double cosine = (Double) assessor.json("$.items[0].scoreBreakdown.cosine");
        double expected = Math.round((0.6 * cosine + 0.4) * 10000.0) / 10000.0;
        assertThat((Double) assessor.json("$.items[0].scoreBreakdown.clauseEvidence")).isCloseTo(expected, within(1e-4));
        assertThat((Integer) assessor.json("$.items[0].scoreBreakdown.keywordRank")).isEqualTo(1);
        // 只有该条款命中了关键词，其余候选（仅向量）被判 NONE 丢弃
        assertThat(clauseNos).containsExactly("SYN-LXFD-04-001");
    }

    // ================================================================== 4. 库外问题拒答

    @Test
    void outOfLibraryQueryRefusesWithScopeSuggestedActionsAndSkippedAiCall() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/search", Map.of("query", OUT_OF_LIBRARY_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);

        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((Boolean) assessor.json("$.insufficientEvidence")).isTrue();
        assertThat((List<Object>) assessor.json("$.items")).isEmpty();
        assertThat((List<Object>) assessor.json("$.ai.citations")).isEmpty();
        assertThat((String) assessor.json("$.insufficientReason")).isEqualTo("NO_KEYWORD_AND_LOW_SEMANTIC");
        assertThat((Boolean) assessor.json("$.degraded")).isTrue();
        assertThat((String) assessor.json("$.degradeReason")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((Boolean) assessor.json("$.ai.degraded")).isTrue();
        assertThat((String) assessor.json("$.ai.degradeReason")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((Object) assessor.json("$.ai.confidence")).isNull();
        assertThat((Object) assessor.json("$.ai.generatedAt")).isNull();
        assertThat((Double) assessor.json("$.topScore")).isLessThan((Double) assessor.json("$.threshold"));
        assertThat((Integer) assessor.json("$.keywordHitCount")).isZero();
        assertThat((Double) assessor.json("$.top1Cosine")).isLessThan(0.5);
        assertThat((Object) assessor.json("$.rawScores")).isNull();
        // 已检索范围仍返回（说明“查过哪些库”）
        assertThat((Integer) assessor.json("$.searchScope.documents")).isGreaterThanOrEqualTo(1);
        assertThat((Integer) assessor.json("$.searchScope.clauses")).isEqualTo(44);
        assertThat((Integer) assessor.json("$.searchScope.indexedChunks")).isEqualTo(44);

        // 建议动作（枚举码）与告警
        List<String> actionCodes = assessor.json("$.ai.suggestedActions[*].code");
        assertThat(actionCodes).contains("ADD_KEYWORDS", "MANUAL_PICK_CLAUSE", "UPLOAD_STANDARD", "ENABLE_HISTORY");
        assertThat(actionCodes).doesNotContain("RETRY");
        assertThat((String) assessor.json("$.ai.suggestedActions[0].label")).isEqualTo("补充关键词后重试");
        assertThat((List<String>) assessor.json("$.ai.warnings[*].code")).contains("DEGRADED");

        // recordSkipped 留痕：aiCallId 非空，ai_call_log 有 REJECTED_INSUFFICIENT_EVIDENCE 行
        String aiCallId = assessor.json("$.ai.aiCallId");
        assertThat(aiCallId).isNotBlank();
        Map<String, Object> call = jdbcTemplate.queryForMap("""
                SELECT purpose, status, error_message, actor_id, request_excerpt, model_name
                  FROM ai_call_log WHERE ai_call_id = ?::uuid
                """, aiCallId);
        assertThat(call.get("purpose")).isEqualTo("F1_MATCH");
        assertThat(call.get("status")).isEqualTo("REJECTED_INSUFFICIENT_EVIDENCE");
        assertThat(call.get("error_message")).isEqualTo("NO_KEYWORD_AND_LOW_SEMANTIC");
        assertThat(call.get("request_excerpt")).isEqualTo(OUT_OF_LIBRARY_QUERY);
        assertThat(call.get("model_name")).isEqualTo("");

        // 阈值拒答不调重排模型：本次检索没有 F1_MATCH 的 SUCCEEDED/FAILED 调用
        long logId = Long.parseLong((String) assessor.json("$.retrievalLogId"));
        assertThat(count("SELECT count(*) FROM retrieval_log WHERE id = ? AND insufficient = true "
                + "AND insufficient_reason = 'NO_KEYWORD_AND_LOW_SEMANTIC' AND ai_status = 'INSUFFICIENT_EVIDENCE' "
                + "AND ai_call_id = ?::uuid", logId, aiCallId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'F1_MATCH' AND status IN ('SUCCEEDED','FAILED')"))
                .isZero();
        if (fakeAiGateway != null) {
            assertThat(fakeAiGateway.lastRerankCommand()).isNull();
            assertThat(fakeAiGateway.skippedReasons()).containsExactly("NO_KEYWORD_AND_LOW_SEMANTIC");
        }
    }

    // ================================================================== 5. 过滤与入参校验

    @Test
    void filtersAndValidationBehaveAsContract() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();

        // includeCustomUnverified=false：演示库是 CUSTOM → 全部排除 → NO_CANDIDATES
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "filters", filters(false, false)));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((String) assessor.json("$.insufficientReason")).isEqualTo("NO_CANDIDATES");
        assertThat((List<Object>) assessor.json("$.items")).isEmpty();
        assertThat((Integer) assessor.json("$.searchScope.documents")).isZero();
        assertThat((Integer) assessor.json("$.searchScope.clauses")).isZero();
        assertThat((Integer) assessor.json("$.searchScope.indexedChunks")).isZero();
        assertThat((List<String>) assessor.json("$.ai.suggestedActions[*].code")).contains("ADD_KEYWORDS",
                "MANUAL_PICK_CLAUSE", "UPLOAD_STANDARD", "ENABLE_HISTORY");

        // libraryIds 不存在 → 无结果（NO_CANDIDATES）
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "libraryIds", List.of("999999")));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.insufficientReason")).isEqualTo("NO_CANDIDATES");
        assertThat((Integer) assessor.json("$.searchScope.documents")).isZero();

        // libraryIds 指向演示库 → 正常命中
        Long demoDocId = jdbcTemplate.queryForObject(
                "SELECT id FROM standard_document WHERE standard_no = ?", Long.class, DEMO_STANDARD_NO);
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "libraryIds", List.of(String.valueOf(demoDocId))));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat((Integer) assessor.json("$.searchScope.documents")).isEqualTo(1);

        // 行业过滤不匹配（演示库 WIND_POWER）→ NO_CANDIDATES
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "filters", Map.of("industry", "COAL_MINE")));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.insufficientReason")).isEqualTo("NO_CANDIDATES");

        // topK=2 → 最多 2 条
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "topK", 2));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((List<?>) assessor.json("$.items")).hasSize(2);

        // 400 SAE-RET-1001：libraryIds 空数组 / topK=9 / query 过短
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "libraryIds", List.of()));
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("libraryIds");
        assertThat((String) assessor.json("$.fieldErrors[0].reason")).contains("不能为空数组");

        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "topK", 9));
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("topK");

        assessor.post("/api/retrieval/search", body("query", "a"));
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("query");

        assessor.post("/api/retrieval/search", Map.of());
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("query");

        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "filters", Map.of("includeHistory", "yes")));
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("filters.includeHistory");

        // projectId 不存在 → 404 SAE-RET-2001（不被吞成 200）
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "projectId", "999999"));
        assertProblem(assessor, 404, "SAE-RET-2001");
    }

    // ================================================================== 6. 权限

    @Test
    void permissionsForSearchTestStatusIndexAndFeedback() throws Exception {
        TestApi admin = admin();
        String vid = importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();

        // ASSESSOR 可检索（200）
        assessor.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);

        // ASSESSOR 访问 ADMIN 端点 → 403 SAE-AUTH-3003
        assessor.post("/api/retrieval/test", Map.of("query", FIRE_QUERY));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.get("/api/retrieval/status");
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/retrieval/index", Map.of());
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/retrieval/index", Map.of("versionId", vid));
        assertProblem(assessor, 403, "SAE-AUTH-3003");

        // ADMIN 可用 /test 与 /status
        admin.post("/api/retrieval/test", Map.of("query", FIRE_QUERY));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        admin.get("/api/retrieval/status");
        assertThat(admin.response().getStatus()).isEqualTo(200);

        // 未登录 → 401 SAE-AUTH-3001
        TestApi anonymous = newApi();
        anonymous.refreshCsrf();
        anonymous.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
        anonymous.get("/api/retrieval/status");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
        anonymous.get("/api/retrieval/feedback");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
        anonymous.post("/api/retrieval/feedback", Map.of("clauseId", "1", "reason", "NOT_RELEVANT"));
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }

    // ================================================================== 7. /test：rawScores 与 timing

    @Test
    void adminTestEndpointReturnsRawScoresAndTiming() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);
        admin.post("/api/retrieval/test", Map.of("query", FIRE_QUERY));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");

        List<Map<String, Object>> rawScores = admin.json("$.rawScores");
        assertThat(rawScores).isNotEmpty().hasSizeLessThanOrEqualTo(8);
        // 候选上限 candidate-limit=8，演示库 44 条里两路召回 > 8 条 → 满 8 条
        assertThat(rawScores).hasSize(8);
        for (Map<String, Object> raw : rawScores) {
            assertThat(raw).containsKeys("clauseId", "clauseNo", "chunkId", "rrf", "keywordRank", "vectorRank",
                    "cosine", "keywordHits", "matchedTerms", "clauseEvidence");
            assertThat(raw.get("clauseId")).isInstanceOf(String.class);
            assertThat(raw.get("chunkId")).isInstanceOf(String.class);
            assertThat((Double) raw.get("rrf")).isGreaterThan(0.0);
            assertThat((Integer) raw.get("keywordHits")).isGreaterThanOrEqualTo(0);
            assertThat((Double) raw.get("clauseEvidence")).isGreaterThanOrEqualTo(0.0);
            assertThat((List<?>) raw.get("matchedTerms")).isNotNull();
        }
        // 按候选顺序（rrf 降序）：第一条的 rrf 最大；灭火器条款在候选内，keywordRank=2（关键词通道按命中词数粗排）、
        // vectorRank 非空、cosine>0、命中 8 个去重词
        assertThat((Double) rawScores.get(0).get("rrf")).isEqualTo(rawScores.stream()
                .mapToDouble(r -> (Double) r.get("rrf")).max().orElse(0.0));
        Map<String, Object> fireRaw = rawScores.stream().filter(r -> "SYN-LXFD-04-001".equals(r.get("clauseNo")))
                .findFirst().orElseThrow(() -> new AssertionError("rawScores 缺少 SYN-LXFD-04-001"));
        assertThat((Integer) fireRaw.get("keywordRank")).isEqualTo(2);
        assertThat((Integer) fireRaw.get("vectorRank")).isGreaterThanOrEqualTo(1);
        assertThat((Double) fireRaw.get("cosine")).isGreaterThan(0.0);
        assertThat((Integer) fireRaw.get("keywordHits")).isEqualTo(8);
        assertThat((List<String>) fireRaw.get("matchedTerms")).contains("灭火器", "检查", "压力", "风机", "机舱");
        assertThat((String) fireRaw.get("clauseId")).isNotBlank();
        assertThat((String) fireRaw.get("chunkId")).isNotBlank();
        // 候选里最高 clauseEvidence 即全局 evidenceScore
        double maxEvidence = rawScores.stream().mapToDouble(r -> (Double) r.get("clauseEvidence")).max().orElse(0.0);
        assertThat((Double) admin.json("$.evidenceScore")).isCloseTo(maxEvidence, within(1e-9));

        // timing 分解
        Map<String, Object> timing = admin.json("$.timing");
        assertThat(timing).containsKeys("normalizeMs", "keywordMs", "vectorMs", "rerankMs", "totalMs");
        assertThat((Integer) timing.get("totalMs")).isEqualTo((Integer) admin.json("$.tookMs"));
        assertThat((Integer) timing.get("totalMs")).isGreaterThanOrEqualTo(0);
        assertThat((Integer) timing.get("normalizeMs")).isGreaterThanOrEqualTo(0);
        assertThat((Integer) timing.get("keywordMs")).isGreaterThanOrEqualTo(0);
        assertThat((Integer) timing.get("vectorMs")).isGreaterThanOrEqualTo(0);
        assertThat((Integer) timing.get("rerankMs")).isGreaterThanOrEqualTo(0);

        // 拒答时 /test 仍返回 rawScores（前 candidateLimit 条候选的原始分），但 /search 不返回
        admin.post("/api/retrieval/test", Map.of("query", OUT_OF_LIBRARY_QUERY));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.ai.aiStatus")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((List<Map<String, Object>>) admin.json("$.rawScores")).isNotEmpty();
        admin.post("/api/retrieval/search", Map.of("query", OUT_OF_LIBRARY_QUERY));
        assertThat((Object) admin.json("$.rawScores")).isNull();
    }

    // ================================================================== 8. 停用后不可搜 / includeHistory 可搜

    @Test
    void deactivatedVersionHiddenByDefaultButSearchableWithIncludeHistory() throws Exception {
        TestApi admin = admin();
        String vid = importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();

        assessor.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat((List<String>) assessor.json("$.items[*].clauseNo")).contains("SYN-LXFD-04-001");

        // 管理员废止演示版本（deactivate-preview → confirmToken → deactivate）
        admin.post("/api/kb/versions/" + vid + "/deactivate-preview", Map.of("action", "DEPRECATE"));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        String token = admin.json("$.confirmToken");
        admin.post("/api/kb/versions/" + vid + "/deactivate",
                Map.of("confirmToken", token, "reason", "演示：废止后检索验证"));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.version.effectStatus")).isEqualTo("REPEALED");

        // 默认检索：已废止版本不出现 → 无候选拒答
        assessor.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((String) assessor.json("$.insufficientReason")).isEqualTo("NO_CANDIDATES");
        assertThat((List<Object>) assessor.json("$.items")).isEmpty();
        assertThat((Integer) assessor.json("$.searchScope.documents")).isZero();
        assertThat((List<String>) assessor.json("$.ai.suggestedActions[*].code")).contains("ENABLE_HISTORY");

        // includeHistory=true：又能找到，且 effectStatus=REPEALED（历史版本仅供参考）
        assessor.post("/api/retrieval/search", body("query", FIRE_QUERY, "filters", filters(true, true)));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        List<String> clauseNos = assessor.json("$.items[*].clauseNo");
        assertThat(clauseNos).contains("SYN-LXFD-04-001");
        List<String> effectStatuses = assessor.json("$.items[*].effectStatus");
        assertThat(effectStatuses).containsOnly("REPEALED");
        assertThat((String) assessor.json("$.items[0].effectStatus")).isEqualTo("REPEALED");
        assertThat((String) assessor.json("$.ai.citations[0].statusAtCitation")).isEqualTo("REPEALED");
        assertThat((String) assessor.json("$.ai.citations[0].currentStatus")).isEqualTo("REPEALED");
        // 此时因 includeHistory=true，拒答建议动作不会再出现 ENABLE_HISTORY（此分支为生成态，无建议动作）
        assertThat((List<Object>) assessor.json("$.ai.suggestedActions")).isEmpty();
    }

    // ================================================================== 9. retrieval_log 落库字段

    @Test
    void retrievalLogRowCapturesQueryMetricsFiltersAndProfile() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();
        Long assessorId = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class,
                ASSESSOR_USERNAME);
        Long projectId = jdbcTemplate.queryForObject(
                "SELECT id FROM project WHERE code = 'SYN-WIND-001' AND deleted_at IS NULL", Long.class);
        Long profileId = jdbcTemplate.queryForObject(
                "SELECT enterprise_profile_id FROM project WHERE id = ?", Long.class, projectId);

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("query", FIRE_QUERY);
        request.put("projectId", String.valueOf(projectId));
        request.put("topK", 3);
        request.put("filters", Map.of("industry", "WIND_POWER", "domain", "消防与应急",
                "includeHistory", false, "includeCustomUnverified", true, "mandatoryOnly", false));
        assessor.post("/api/retrieval/search", request);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat((List<?>) assessor.json("$.items")).hasSize(3);

        long logId = Long.parseLong((String) assessor.json("$.retrievalLogId"));
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT query, normalized_query, expanded_terms::text AS expanded_terms, library_ids::text AS library_ids,
                       filters::text AS filters, enterprise_profile_id, top_k, result_clause_ids::text AS result_clause_ids,
                       top1_cosine, keyword_hit_count, evidence_score, insufficient, insufficient_reason, degraded,
                       degrade_reason, ai_status, ai_call_id::text AS ai_call_id, took_ms, actor_id
                  FROM retrieval_log WHERE id = ?
                """, logId);
        assertThat(row.get("query")).isEqualTo(FIRE_QUERY);
        assertThat((String) row.get("normalized_query")).isNotBlank().doesNotContain("，");
        assertThat((String) row.get("expanded_terms")).contains("灭火器材").contains("消防器材");
        assertThat(row.get("library_ids")).isEqualTo("[]");
        String filtersJson = (String) row.get("filters");
        assertThat(filtersJson).contains("\"industry\"").contains("WIND_POWER").contains("消防与应急")
                .contains("\"includeCustomUnverified\"").contains("true");
        assertThat(row.get("enterprise_profile_id")).isEqualTo(profileId);
        assertThat(row.get("top_k")).isEqualTo(3);
        String resultClauseIds = (String) row.get("result_clause_ids");
        assertThat(resultClauseIds).contains((String) assessor.json("$.items[0].clauseId"));
        assertThat((Integer) ((Number) row.get("keyword_hit_count")).intValue()).isGreaterThanOrEqualTo(2);
        assertThat(((Number) row.get("top1_cosine")).doubleValue()).isGreaterThan(0.0);
        assertThat(((Number) row.get("evidence_score")).doubleValue())
                .isCloseTo((Double) assessor.json("$.topScore"), within(1e-4));
        assertThat(row.get("insufficient")).isEqualTo(false);
        assertThat(row.get("insufficient_reason")).isNull();
        assertThat(row.get("degraded")).isEqualTo(false);
        assertThat(row.get("degrade_reason")).isNull();
        assertThat(row.get("ai_status")).isEqualTo("GENERATED_DRAFT");
        assertThat(row.get("ai_call_id")).isEqualTo(assessor.json("$.ai.aiCallId"));
        assertThat(row.get("took_ms")).isEqualTo(assessor.json("$.tookMs"));
        assertThat(row.get("actor_id")).isEqualTo(assessorId);

        // 档案上下文进入重排请求（profileSummary：企业/场站 + 行业 + 设备，≤120 字）
        if (fakeAiGateway != null) {
            assertThat(fakeAiGateway.lastRerankCommand()).isNotNull();
            String profileSummary = fakeAiGateway.lastRerankCommand().profileSummary();
            assertThat(profileSummary).contains("示范陆上风电场（合成）").contains("行业：陆上风电").contains("设备：");
            assertThat(profileSummary.length()).isLessThanOrEqualTo(120);
            assertThat(fakeAiGateway.lastRerankCommand().actorId()).isEqualTo(assessorId);
            assertThat(fakeAiGateway.lastRerankCommand().refType()).isEqualTo("RETRIEVAL");
            assertThat(fakeAiGateway.lastRerankCommand().promptVersion()).isNull();
        }

        // 拒答也落库：insufficient / insufficient_reason / result_clause_ids=[] / ai_call_id
        assessor.post("/api/retrieval/search", Map.of("query", OUT_OF_LIBRARY_QUERY));
        long refusedId = Long.parseLong((String) assessor.json("$.retrievalLogId"));
        Map<String, Object> refused = jdbcTemplate.queryForMap("""
                SELECT insufficient, insufficient_reason, degraded, degrade_reason, ai_status,
                       result_clause_ids::text AS result_clause_ids, ai_call_id::text AS ai_call_id, top_k
                  FROM retrieval_log WHERE id = ?
                """, refusedId);
        assertThat(refused.get("insufficient")).isEqualTo(true);
        assertThat(refused.get("insufficient_reason")).isEqualTo("NO_KEYWORD_AND_LOW_SEMANTIC");
        assertThat(refused.get("degraded")).isEqualTo(true);
        assertThat(refused.get("degrade_reason")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat(refused.get("ai_status")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat(refused.get("result_clause_ids")).isEqualTo("[]");
        assertThat(refused.get("ai_call_id")).isNotNull().isEqualTo(assessor.json("$.ai.aiCallId"));
        assertThat(refused.get("top_k")).isEqualTo(5);
    }

    // ================================================================== 10. ai_call_log 记录（EMBED_DOC / EMBED_QUERY / F1_MATCH）

    @Test
    void aiCallLogRecordsEmbedDocEmbedQueryAndF1Match() throws Exception {
        TestApi admin = admin();
        String vid = importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assessor.post("/api/retrieval/search", Map.of("query", OUT_OF_LIBRARY_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);

        // 索引（EMBED_DOC）：refType=KB_VERSION、refId=版本 id、purpose=EMBED_DOC、status=SUCCEEDED、model=stub-embed-v1
        Map<String, Object> embedDoc = jdbcTemplate.queryForMap("""
                SELECT purpose, status, model_name, ref_type, ref_id, total_tokens, duration_ms, cache_hit
                  FROM ai_call_log WHERE purpose = 'EMBED_DOC' ORDER BY id LIMIT 1
                """);
        assertThat(embedDoc.get("status")).isEqualTo("SUCCEEDED");
        assertThat(embedDoc.get("model_name")).isEqualTo("stub-embed-v1");
        assertThat(embedDoc.get("ref_type")).isEqualTo("KB_VERSION");
        assertThat(embedDoc.get("ref_id")).isEqualTo(vid);
        assertThat(((Number) embedDoc.get("total_tokens")).intValue()).isGreaterThan(0);

        // 检索查询向量化（EMBED_QUERY）：refType=RETRIEVAL_QUERY、actor=评估员
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'EMBED_QUERY' AND status = 'SUCCEEDED' "
                + "AND ref_type = 'RETRIEVAL_QUERY' AND model_name = 'stub-embed-v1' AND actor_id = "
                + "(SELECT id FROM app_user WHERE username = ?)", ASSESSOR_USERNAME)).isEqualTo(2);

        // F1 重排（F1_MATCH）：promptKey/promptVersion/model + 成功 1 条（灭火器问题），拒答问题走 REJECTED
        Map<String, Object> f1 = jdbcTemplate.queryForMap("""
                SELECT status, model_name, prompt_key, prompt_version, ref_type, actor_id
                  FROM ai_call_log WHERE purpose = 'F1_MATCH' AND status = 'SUCCEEDED'
                """);
        assertThat(f1.get("model_name")).isEqualTo("stub-chat-v0");
        assertThat(f1.get("prompt_key")).isEqualTo("f1-match");
        assertThat(f1.get("prompt_version")).isEqualTo("f1-match@v1");
        assertThat(f1.get("ref_type")).isEqualTo("RETRIEVAL");
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'F1_MATCH' AND status = 'REJECTED_INSUFFICIENT_EVIDENCE'"))
                .isEqualTo(1);

        // retrieval_log.ai_call_id 全部能关联到 ai_call_log（弱引用完整性）
        assertThat(count("SELECT count(*) FROM retrieval_log r JOIN ai_call_log a ON a.ai_call_id = r.ai_call_id"))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM retrieval_log WHERE ai_call_id IS NULL")).isZero();
    }
}
