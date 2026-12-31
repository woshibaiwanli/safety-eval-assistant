package com.sae;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sae.ai.api.AiDegradeReason;
import com.sae.retrieval.support.RetrievalItBase;
import com.sae.retrieval.support.RetrievalTestAiConfig;
import com.sae.support.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/**
 * 降级集成测试（用测试假网关模拟模型侧故障；真实 Stub 复核时 -Dsae.test.fake-ai=false 会让本类用例跳过）：
 *
 * <ol>
 *   <li>KB_INDEX 遇到 AI_NOT_CONFIGURED → 任务永久失败（FAILED / SAE-AI-4005，不重试），indexedChunks=0；</li>
 *   <li>检索时 embedding 抛 EMBEDDING_UNAVAILABLE + rerank 返回 succeeded=false(AI_NOT_CONFIGURED)：
 *       仍返回 200（不出现 503/500），degraded=true、aiStatus=NOT_GENERATED、degradeReason=AI_NOT_CONFIGURED
 *       （rerank 失败优先于 embedding 失败）、items 非空（关键词通道）且 relevance/confidence/matchReason 为 null、
 *       warnings 含 DEGRADED、suggestedActions 含 RETRY、citations 与 items 对齐；</li>
 *   <li>仅 embedding 不可用：关键词候选照常重排 → GENERATED_DRAFT，degraded=true、degradeReason=EMBEDDING_UNAVAILABLE、
 *       warnings 含 DEGRADED（向量通道不可用），候选 cosine 为 null、source=KEYWORD。</li>
 * </ol>
 */
@Import(RetrievalTestAiConfig.class)
class RetrievalDegradeIT extends RetrievalItBase {

    @Test
    void indexPermanentFailureAndSearchDegradeWithout5xx() throws Exception {
        assumeTrue(fakeAiGateway != null, "需要测试用 FakeAiGateway（-Dsae.test.fake-ai=false 时跳过降级用例）");
        TestApi admin = admin();

        // ① 索引：embed 抛 AI_NOT_CONFIGURED → 永久失败 SAE-AI-4005（不重试）
        fakeAiGateway.failEmbedWith(AiDegradeReason.AI_NOT_CONFIGURED);
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        admin.get("/api/jobs?type=KB_INDEX&pageSize=1");
        String jobId = admin.json("$.items[0].jobId");
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-AI-4005");
        assertThat((String) admin.json("$.errorMessage")).contains("未配置真实模型");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM job WHERE job_type = 'KB_INDEX' AND state = 'FAILED'")).isEqualTo(1);
        // 失败后没有任何向量写入
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding")).isZero();
        admin.get("/api/retrieval/status");
        assertThat((Integer) admin.json("$.indexedChunks")).isZero();
        assertThat((Integer) admin.json("$.chunks")).isEqualTo(44);

        // ② 检索：embedding 不可用 + rerank 降级 → 200、NOT_GENERATED、degradeReason=AI_NOT_CONFIGURED、候选照常返回
        fakeAiGateway.failEmbedWith(AiDegradeReason.EMBEDDING_UNAVAILABLE);
        fakeAiGateway.degradeRerankWith(AiDegradeReason.AI_NOT_CONFIGURED);
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat(assessor.response().getContentType()).contains("application/json");

        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("NOT_GENERATED");
        assertThat((Boolean) assessor.json("$.degraded")).isTrue();
        assertThat((String) assessor.json("$.degradeReason")).isEqualTo("AI_NOT_CONFIGURED");
        assertThat((Boolean) assessor.json("$.ai.degraded")).isTrue();
        assertThat((String) assessor.json("$.ai.degradeReason")).isEqualTo("AI_NOT_CONFIGURED");
        assertThat((Object) assessor.json("$.ai.confidence")).isNull();
        assertThat((Object) assessor.json("$.ai.generatedAt")).isNull();
        assertThat((Boolean) assessor.json("$.insufficientEvidence")).isFalse();
        assertThat((String) assessor.json("$.ai.aiCallId")).isNotBlank();

        // 候选仍返回（关键词通道，按关键词粗排顺序），但没有 AI 说明字段
        List<String> clauseNos = assessor.json("$.items[*].clauseNo");
        assertThat(clauseNos).isNotEmpty();
        assertThat(clauseNos).contains("SYN-LXFD-04-001");
        // 纯关键词通道：TOP1 是 trgm 粗排第 1 的条款（04-005 动火作业管理，正文也提到灭火器）
        assertThat(clauseNos.get(0)).isEqualTo("SYN-LXFD-04-005");
        assertThat((Object) assessor.json("$.items[0].relevance")).isNull();
        assertThat((Object) assessor.json("$.items[0].confidence")).isNull();
        assertThat((Object) assessor.json("$.items[0].matchReason")).isNull();
        assertThat((String) assessor.json("$.items[0].source")).isEqualTo("KEYWORD");
        assertThat((Object) assessor.json("$.items[0].scoreBreakdown.cosine")).isNull();
        assertThat((Integer) assessor.json("$.items[0].scoreBreakdown.keywordRank")).isEqualTo(1);
        assertThat((Object) assessor.json("$.items[0].scoreBreakdown.vectorRank")).isNull();
        // 证据分：仅关键词部分（0.4*min(hits/2,1) = 0.4）≥ 阈值 0.35
        assertThat((Double) assessor.json("$.items[0].scoreBreakdown.clauseEvidence")).isEqualTo(0.4);
        assertThat((Double) assessor.json("$.top1Cosine")).isZero();

        // 告警 / 建议动作 / citations
        List<String> warningCodes = assessor.json("$.ai.warnings[*].code");
        assertThat(warningCodes).contains("DEGRADED", "CUSTOM_UNVERIFIED");
        assertThat((List<String>) assessor.json("$.ai.warnings[*].message"))
                .anyMatch(m -> m.contains("AI 说明暂不可用") && m.contains("AI_NOT_CONFIGURED"));
        List<String> actionCodes = assessor.json("$.ai.suggestedActions[*].code");
        assertThat(actionCodes).contains("RETRY");
        assertThat((String) assessor.json("$.ai.suggestedActions[0].label")).isEqualTo("重试获取 AI 说明");
        assertThat((List<?>) assessor.json("$.ai.citations")).hasSize(clauseNos.size());
        assertThat((String) assessor.json("$.ai.citations[0].clauseNo")).isEqualTo(clauseNos.get(0));
        assertThat((String) assessor.json("$.ai.citations[0].quote")).isEqualTo(assessor.json("$.items[0].quote"));
        // 不出现 503/500 错误码或 problem+json
        assertThat(assessor.body()).doesNotContain("SAE-RET-4001").doesNotContain("SAE-SYS-5000")
                .doesNotContain("SAE-AI-4005").doesNotContain("problem+json");

        // 检索日志：degraded/degrade_reason/ai_status 正确落库，ai_call_id 指向 rerank 的 FAILED 记录
        Map<String, Object> log = jdbcTemplate.queryForMap("""
                SELECT degraded, degrade_reason, ai_status, insufficient, ai_call_id::text AS ai_call_id
                  FROM retrieval_log ORDER BY id DESC LIMIT 1
                """);
        assertThat(log.get("degraded")).isEqualTo(true);
        assertThat(log.get("degrade_reason")).isEqualTo("AI_NOT_CONFIGURED");
        assertThat(log.get("ai_status")).isEqualTo("NOT_GENERATED");
        assertThat(log.get("insufficient")).isEqualTo(false);
        assertThat(log.get("ai_call_id")).isNotNull().isEqualTo(assessor.json("$.ai.aiCallId"));
        Map<String, Object> call = jdbcTemplate.queryForMap(
                "SELECT purpose, status, error_code, error_message FROM ai_call_log WHERE ai_call_id = ?::uuid",
                (String) log.get("ai_call_id"));
        assertThat(call.get("purpose")).isEqualTo("F1_MATCH");
        assertThat(call.get("status")).isEqualTo("FAILED");
        assertThat(call.get("error_code")).isEqualTo("SAE-AI-4005");
        // 查询向量化也留了一条 FAILED 日志（EMBED_QUERY）
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'EMBED_QUERY' AND status = 'FAILED' "
                + "AND error_message LIKE '%EMBEDDING_UNAVAILABLE%'")).isEqualTo(1);
    }

    @Test
    void embeddingOnlyFailureDegradesToKeywordChannel() throws Exception {
        assumeTrue(fakeAiGateway != null, "需要测试用 FakeAiGateway（-Dsae.test.fake-ai=false 时跳过降级用例）");
        TestApi admin = admin();
        // 索引正常完成（44 条已向量化）
        importDemoAndAwaitIndex(admin);
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding WHERE is_active")).isEqualTo(44);

        // 只让“查询向量化”失败：向量通道不可用 → 仅关键词 → 仍可重排生成草稿，但标记 degraded=EMBEDDING_UNAVAILABLE
        fakeAiGateway.failEmbedWith(AiDegradeReason.EMBEDDING_UNAVAILABLE);
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/search", Map.of("query", FIRE_QUERY));
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat((Boolean) assessor.json("$.degraded")).isTrue();
        assertThat((String) assessor.json("$.degradeReason")).isEqualTo("EMBEDDING_UNAVAILABLE");
        assertThat((Boolean) assessor.json("$.ai.degraded")).isTrue();
        assertThat((String) assessor.json("$.ai.degradeReason")).isEqualTo("EMBEDDING_UNAVAILABLE");
        assertThat((String) assessor.json("$.ai.confidence")).isEqualTo("HIGH");
        List<String> clauseNos = assessor.json("$.items[*].clauseNo");
        assertThat(clauseNos).isNotEmpty();
        assertThat(clauseNos).contains("SYN-LXFD-04-001");
        // 仅关键词通道：候选顺序 = 关键词粗排名次（04-005 第 1、04-001 第 5）
        assertThat(clauseNos.get(0)).isEqualTo("SYN-LXFD-04-005");
        assertThat((String) assessor.json("$.items[0].source")).isEqualTo("KEYWORD");
        assertThat((Object) assessor.json("$.items[0].scoreBreakdown.cosine")).isNull();
        assertThat((Object) assessor.json("$.items[0].scoreBreakdown.vectorRank")).isNull();
        assertThat((Integer) assessor.json("$.items[0].scoreBreakdown.keywordRank")).isEqualTo(1);
        assertThat((Double) assessor.json("$.top1Cosine")).isZero();
        // 告警 DEGRADED 的文案是“向量通道不可用，本次仅按关键词召回”
        List<String> warningCodes = assessor.json("$.ai.warnings[*].code");
        assertThat(warningCodes).contains("DEGRADED");
        assertThat((List<String>) assessor.json("$.ai.warnings[*].message"))
                .anyMatch(m -> m.contains("向量通道不可用") && m.contains("仅按关键词召回"));
        // 检索日志
        Map<String, Object> log = jdbcTemplate.queryForMap(
                "SELECT degraded, degrade_reason, ai_status, top1_cosine FROM retrieval_log ORDER BY id DESC LIMIT 1");
        assertThat(log.get("degraded")).isEqualTo(true);
        assertThat(log.get("degrade_reason")).isEqualTo("EMBEDDING_UNAVAILABLE");
        assertThat(log.get("ai_status")).isEqualTo("GENERATED_DRAFT");
        assertThat(((Number) log.get("top1_cosine")).doubleValue()).isZero();
    }
}
