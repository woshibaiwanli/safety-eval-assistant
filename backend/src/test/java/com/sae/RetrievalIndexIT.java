package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.retrieval.support.RetrievalItBase;
import com.sae.retrieval.support.RetrievalTestAiConfig;
import com.sae.support.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/**
 * 索引任务（KB_INDEX）与发布/导入挂钩集成测试：
 * 手工重建全部索引（202 + awaitJob + 结果摘要）、Idempotency-Key 幂等、草稿版本 409 KB-2003、
 * 不存在版本 404 RET-2001、非法 versionId 400 RET-1001、无版本时 all 任务 0 条成功、
 * 发布新标准自动产生 KB_INDEX 任务并最终成功（幂等 key = kb-index-<vid>-<indexVersion>）、审计 RETRIEVAL_INDEX_REQUESTED。
 */
@Import(RetrievalTestAiConfig.class)
class RetrievalIndexIT extends RetrievalItBase {

    @Test
    void manualIndexAllSucceedsIsIdempotentAndAudited() throws Exception {
        TestApi admin = admin();
        // 演示导入会自动提交一次 KB_INDEX（versionId=演示版本），先等它成功
        importDemoAndAwaitIndex(admin);
        assertThat(count("SELECT count(*) FROM job WHERE job_type = 'KB_INDEX' AND state = 'SUCCEEDED'")).isEqualTo(1);

        // 手工重建全部索引：{} → 202 JobDto（type=KB_INDEX）→ awaitJob SUCCEEDED → 结果摘要
        admin.post("/api/retrieval/index", Map.of());
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String jobId = admin.json("$.jobId");
        assertThat((String) admin.json("$.type")).isEqualTo("KB_INDEX");
        assertThat((String) admin.json("$.state")).isIn("PENDING", "RUNNING", "SUCCEEDED");
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("SUCCEEDED");
        assertThat((String) admin.json("$.result.modelId")).isEqualTo("stub-embed-v1");
        assertThat((Integer) admin.json("$.result.versions")).isEqualTo(1);
        assertThat((Integer) admin.json("$.result.chunks")).isEqualTo(44);
        // 幂等可重跑：每个 chunk 仍只有 1 条 active 向量（旧 active 已停用，不是叠加）
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding WHERE is_active")).isEqualTo(44);
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding WHERE is_active AND embedding_model_id = 'stub-embed-v1'"))
                .isEqualTo(44);
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding WHERE is_active = false")).isEqualTo(44);

        // Idempotency-Key：同 key 重复提交返回同一 job（不新建）
        postWithHeader(admin, "/api/retrieval/index", Map.of(), "Idempotency-Key", "it-idx-all-1");
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String firstJobId = admin.json("$.jobId");
        assertThat(firstJobId).isNotEqualTo(jobId);
        postWithHeader(admin, "/api/retrieval/index", Map.of(), "Idempotency-Key", "it-idx-all-1");
        assertThat(admin.response().getStatus()).isEqualTo(202);
        assertThat((String) admin.json("$.jobId")).isEqualTo(firstJobId);
        assertThat(awaitJob(admin, firstJobId, 30_000)).isEqualTo("SUCCEEDED");
        assertThat(count("SELECT count(*) FROM job WHERE job_type = 'KB_INDEX'")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM job WHERE idempotency_key = 'it-idx-all-1'")).isEqualTo(1);

        // 审计 RETRIEVAL_INDEX_REQUESTED：3 次提交 3 条（同 key 重复提交也记一次请求）
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'RETRIEVAL_INDEX_REQUESTED'")).isEqualTo(3);
        admin.get("/api/audit-events?eventType=RETRIEVAL_INDEX_REQUESTED&pageSize=10");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        Map<String, Object> latest = admin.json("$.items[0]");
        assertThat(latest.get("eventType")).isEqualTo("RETRIEVAL_INDEX_REQUESTED");
        assertThat(latest.get("targetType")).isEqualTo("JOB");
        assertThat((String) latest.get("summary")).contains("全部现行版本");
        Map<String, Object> detail = (Map<String, Object>) latest.get("detail");
        assertThat(detail.get("all")).isEqualTo(true);
        assertThat(detail.get("jobId")).isEqualTo(firstJobId);

        // 状态仍为 44/44
        admin.get("/api/retrieval/status");
        assertThat((Integer) admin.json("$.indexedChunks")).isEqualTo(44);
    }

    @Test
    void rejectsDraftMissingAndInvalidVersionIdsAndAllowsEmptyAllJob() throws Exception {
        TestApi admin = admin();
        // 只建草稿版本（未发布 → 不可索引；也没有已发布版本 → all 任务 0 条成功）
        String docId = KbItSupport.createDocument(admin, "索引校验草稿标准", "IDX-DRAFT-001", "CUSTOM");
        String draftVid = KbItSupport.createVersion(admin, docId, "V1.0");

        // 草稿版本 → 409 SAE-KB-2003
        admin.post("/api/retrieval/index", Map.of("versionId", draftVid));
        assertProblem(admin, 409, "SAE-KB-2003");
        assertThat((String) admin.json("$.detail")).isEqualTo("该版本不是已发布的现行版本，不能建索引");

        // 不存在的版本 → 404 SAE-RET-2001
        admin.post("/api/retrieval/index", Map.of("versionId", "999999"));
        assertProblem(admin, 404, "SAE-RET-2001");

        // 非数字 versionId → 400 SAE-RET-1001 + fieldErrors.versionId
        admin.post("/api/retrieval/index", Map.of("versionId", "abc"));
        assertProblem(admin, 400, "SAE-RET-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("versionId");

        // 以上被拒请求均未产生任务
        assertThat(count("SELECT count(*) FROM job WHERE job_type = 'KB_INDEX'")).isZero();

        // all=true 且没有可索引版本 → 仍提交，任务 0 条成功
        admin.post("/api/retrieval/index", Map.of("all", true));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String jobId = admin.json("$.jobId");
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.result.versions")).isZero();
        assertThat((Integer) admin.json("$.result.chunks")).isZero();
        assertThat((String) admin.json("$.result.modelId")).isEqualTo("stub-embed-v1");
        assertThat((Integer) admin.json("$.progressTotal")).isZero();
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding")).isZero();
        // 审计：all 请求（targetId=jobId，detail.versionId=null）
        Map<String, Object> audit = jdbcTemplate.queryForMap(
                "SELECT target_id, detail->>'all' AS all_flag, detail->>'versionId' AS version_id FROM audit_event "
                        + "WHERE event_type = 'RETRIEVAL_INDEX_REQUESTED' ORDER BY id DESC LIMIT 1");
        assertThat(audit.get("target_id")).isEqualTo(jobId);
        assertThat(audit.get("all_flag")).isEqualTo("true");
        assertThat(audit.get("version_id")).isNull();

        // ASSESSOR 不可提交索引任务 → 403
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/index", Map.of("all", true));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assertThat(count("SELECT count(*) FROM job WHERE job_type = 'KB_INDEX'")).isEqualTo(1);
    }

    @Test
    void publishingStandardAutoSubmitsKbIndexJobAndIndexesChunks() throws Exception {
        TestApi admin = admin();
        // 走 M2 发布流程（CUSTOM 标准 + 1 条条款 → 发布）：发布成功后应自动提交 KB_INDEX
        String vid = KbItSupport.createPublishedVersion(admin, "索引挂钩测试标准", "IDX-HOOK-001");

        Map<String, Object> job = jdbcTemplate.queryForMap(
                "SELECT id, idempotency_key, payload::text AS payload FROM job WHERE job_type = 'KB_INDEX' ORDER BY id DESC LIMIT 1");
        String jobId = String.valueOf(job.get("id"));
        String idempotencyKey = (String) job.get("idempotency_key");
        assertThat(idempotencyKey).startsWith("kb-index-" + vid + "-");
        assertThat((String) job.get("payload")).contains("\"versionId\"").contains(vid);

        // GET /api/jobs?type=KB_INDEX 可见并最终成功
        admin.get("/api/jobs?type=KB_INDEX&pageSize=5");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].jobId")).isEqualTo(jobId);
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("SUCCEEDED");
        assertThat((String) admin.json("$.result.modelId")).isEqualTo("stub-embed-v1");
        assertThat((Integer) admin.json("$.result.versions")).isEqualTo(1);
        assertThat((Integer) admin.json("$.result.chunks")).isEqualTo(1);

        // 落库：1 条 active 向量（model=stub-embed-v1），版本回写 embedding_model_id / index_version / chunk_count
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding e JOIN kb_chunk c ON c.id = e.chunk_id "
                + "WHERE c.standard_version_id = ? AND e.is_active AND e.embedding_model_id = 'stub-embed-v1'",
                Long.parseLong(vid))).isEqualTo(1);
        Map<String, Object> version = jdbcTemplate.queryForMap(
                "SELECT embedding_model_id, index_version, chunk_count FROM standard_version WHERE id = ?",
                Long.parseLong(vid));
        assertThat(version.get("embedding_model_id")).isEqualTo("stub-embed-v1");
        assertThat((String) version.get("index_version")).startsWith("kb-" + vid + "-");
        assertThat(version.get("chunk_count")).isEqualTo(1);

        // 状态：1 部标准 / 1 个版本 / 1 条条款 / 1 个切片 / 已索引 1
        admin.get("/api/retrieval/status");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.documents")).isEqualTo(1);
        assertThat((Integer) admin.json("$.versions")).isEqualTo(1);
        assertThat((Integer) admin.json("$.clauses")).isEqualTo(1);
        assertThat((Integer) admin.json("$.chunks")).isEqualTo(1);
        assertThat((Integer) admin.json("$.indexedChunks")).isEqualTo(1);
        assertThat((Integer) admin.json("$.glossaryTerms")).isEqualTo(12);

        // 发布后即可检索（新标准 CUSTOM 默认参与检索；条款正文含“灭火器”“检查”）
        TestApi assessor = assessor();
        Map<String, Object> search = new LinkedHashMap<>();
        search.put("query", "灭火器需要定期检查吗");
        search.put("filters", Map.of("includeCustomUnverified", true));
        assessor.post("/api/retrieval/search", search);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat((List<String>) assessor.json("$.items[*].clauseNo")).contains("4.1");
        assertThat((String) assessor.json("$.items[0].standardNo")).isEqualTo("IDX-HOOK-001");
        assertThat((Boolean) assessor.json("$.items[0].isCustomUnverified")).isTrue();
    }
}
