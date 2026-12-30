package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.kb.domain.TextHashing;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.core.type.TypeReference;

/**
 * 发布/停用/重建切片集成测试：发布校验各 blocker/warning、发布固化快照与切片、已发布只读、
 * 新版本替代旧版本、废止/被替代（令牌 KB-2007、默认列表不返回、includeInactive 可见）、reindex 任务、
 * 自定义标准“未官方核验”标识贯穿。
 */
@TestPropertySource(properties = {
        "sae.job.poll-interval-ms=80"
})
class KbPublishIT extends IntegrationTestBase {

    private TestApi admin() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        return api;
    }

    private TestApi assessor() throws Exception {
        TestApi api = newApi();
        api.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        return api;
    }

    private long auditCount(String type, String targetId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_event WHERE event_type = ? AND target_id = ?", Long.class, type, targetId);
        return count == null ? 0 : count;
    }

    private static Map<String, Object> anchor(int page, int start, int end) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("page", page);
        a.put("charStart", start);
        a.put("charEnd", end);
        return a;
    }

    private long countLong(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    @Test
    void publishCheckBlocksThenPublishSucceedsWithChunksSnapshotAndAssessorVisibility() throws Exception {
        TestApi admin = admin();
        // 题录不带实施日期：空版本校验应同时报 MISSING_EFFECTIVE_DATE
        Map<String, Object> docBody = KbItSupport.documentBody("发布测试标准", "PUB-WIND-001", "CUSTOM");
        docBody.put("effectiveDate", null);
        admin.post("/api/kb/documents", docBody);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String docId = admin.json("$.documentId");
        String vid = KbItSupport.createVersion(admin, docId, "V1.0");

        // ① 空版本：NO_CLAUSES + 缺核对人 + 缺实施日期；CUSTOM warning
        admin.post("/api/kb/versions/" + vid + "/publish-check", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Boolean) admin.json("$.passed")).isFalse();
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(0);
        assertThat((List<String>) admin.json("$.blockers[*].code"))
                .containsExactly("NO_CLAUSES", "MISSING_REVIEWER", "MISSING_EFFECTIVE_DATE");
        assertThat((List<String>) admin.json("$.warnings[*].code")).containsExactly("CUSTOM_UNVERIFIED");
        assertThat((String) admin.json("$.blockers[0].message")).isEqualTo("版本下没有条款，请先解析或新增条款");
        assertThat((String) admin.json("$.blockers[1].message")).isEqualTo("未填写核对人/核对日期，请在版本信息中补充");
        assertThat((String) admin.json("$.blockers[2].message")).isEqualTo("未填写实施日期");
        assertThat((String) admin.json("$.checkToken")).isNotBlank();
        assertThat((String) admin.json("$.expiresAt")).contains("+08:00");

        // ② 新增长条款（3 段共 542 字 → 发布时切成 2 个 chunk）：缺标签/缺锚点/未标注强制属性
        String para = "应按规定配置灭火器，并定期检查压力表与铅封，发现失压或过期应当立即更换。".repeat(5);
        String text1 = para + "\n" + para + "\n" + para;
        assertThat(text1.length()).isEqualTo(542);
        String c1 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.1", "消防器材配置", text1, null, null));

        admin.post("/api/kb/versions/" + vid + "/publish-check", null);
        assertThat((Boolean) admin.json("$.passed")).isFalse();
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(1);
        assertThat((List<String>) admin.json("$.blockers[*].code"))
                .containsExactly("MISSING_DOMAIN_TAGS", "MISSING_REVIEWER", "MISSING_EFFECTIVE_DATE");
        assertThat((String) admin.json("$.blockers[0].clauseId")).isEqualTo(c1);
        assertThat((String) admin.json("$.blockers[0].message")).isEqualTo("第 4.1 条缺少领域标签");
        assertThat((List<String>) admin.json("$.warnings[*].code"))
                .containsExactly("CUSTOM_UNVERIFIED", "NO_ANCHORS", "UNSPECIFIED_MANDATORY");
        assertThat((String) admin.json("$.warnings[1].message")).isEqualTo("1 条条款没有原文锚点");
        assertThat((String) admin.json("$.warnings[2].message")).isEqualTo("1 条条款未标注强制/推荐属性");

        // ③ 校验未通过仍强行发布 → 409 KB-1003 + fieldErrors（令牌被消费）
        String failToken = admin.json("$.checkToken");
        admin.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", failToken));
        assertProblem(admin, 409, "SAE-KB-1003");
        assertThat((String) admin.json("$.detail")).isEqualTo("发布前校验未通过，共 3 项阻塞");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field"))
                .containsExactly("MISSING_DOMAIN_TAGS", "MISSING_REVIEWER", "MISSING_EFFECTIVE_DATE");
        assertThat((String) admin.json("$.fieldErrors[0].rejectedValue")).isEqualTo(c1);
        // 令牌一次性：已消费的令牌再用 → KB-1003 令牌无效
        admin.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", failToken));
        assertProblem(admin, 409, "SAE-KB-1003");
        assertThat((String) admin.json("$.detail")).isEqualTo("校验令牌无效或已过期，请重新执行发布前校验");
        admin.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", "bogus-token"));
        assertProblem(admin, 409, "SAE-KB-1003");
        // 版本仍为草稿
        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("DRAFT");

        // ④ 补齐：批量标签 + 版本信息
        assertThat(KbItSupport.applyTags(admin, vid, List.of("消防与应急"), true)).isEqualTo(1);
        KbItSupport.patchVersionInfo(admin, vid, 0, "张三", "2026-01-15", "2026-02-01");

        // ⑤ 校验通过，但随后新增无标签条款 → 发布时复检仍失败（不信任令牌时的旧结论）
        admin.post("/api/kb/versions/" + vid + "/publish-check", null);
        assertThat((Boolean) admin.json("$.passed")).isTrue();
        assertThat((List<Object>) admin.json("$.blockers")).isEmpty();
        assertThat((List<String>) admin.json("$.warnings[*].code"))
                .containsExactly("CUSTOM_UNVERIFIED", "NO_ANCHORS", "UNSPECIFIED_MANDATORY");
        String token2 = admin.json("$.checkToken");
        String c2 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.2", "应急演练", "应急演练每半年至少组织一次。",
                "MANDATORY", null));
        admin.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", token2));
        assertProblem(admin, 409, "SAE-KB-1003");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).containsExactly("MISSING_DOMAIN_TAGS");
        assertThat((String) admin.json("$.fieldErrors[0].rejectedValue")).isEqualTo(c2);

        // ⑥ 两条都补上标签后再校验 → 通过；正式发布
        assertThat(KbItSupport.applyTags(admin, vid, List.of("消防与应急"), true)).isEqualTo(2);
        admin.post("/api/kb/versions/" + vid + "/publish-check", null);
        assertThat((Boolean) admin.json("$.passed")).isTrue();
        assertThat((List<String>) admin.json("$.warnings[*].code"))
                .containsExactly("CUSTOM_UNVERIFIED", "NO_ANCHORS", "UNSPECIFIED_MANDATORY");
        assertThat((String) admin.json("$.warnings[1].message")).isEqualTo("2 条条款没有原文锚点");
        assertThat((String) admin.json("$.warnings[2].message")).isEqualTo("1 条条款未标注强制/推荐属性");
        String token3 = admin.json("$.checkToken");

        // 备注超长 → KB-1004，且不消费令牌（随后仍可用同一 token 发布）
        admin.post("/api/kb/versions/" + vid + "/publish",
                Map.of("checkToken", token3, "note", "备".repeat(501)));
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("note");

        Map<String, Object> publishBody = new LinkedHashMap<>();
        publishBody.put("checkToken", token3);
        publishBody.put("note", "首次发布");
        admin.post("/api/kb/versions/" + vid + "/publish", publishBody);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((Boolean) admin.json("$.isCurrent")).isTrue();
        assertThat((String) admin.json("$.publishedAt")).contains("+08:00");
        assertThat((String) admin.json("$.publishedBy")).isEqualTo("1");
        assertThat((String) admin.json("$.publishedNote")).isEqualTo("首次发布");
        assertThat((Boolean) admin.json("$.isCustomUnverified")).isTrue();
        assertThat((Integer) admin.json("$.publishedClauseCount")).isEqualTo(2);
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(2);
        assertThat((Integer) admin.json("$.chunkCount")).isEqualTo(3);
        assertThat((String) admin.json("$.indexVersion")).startsWith("kb-" + vid + "-");
        // create 0 → patch 1 → publish 2
        assertThat((Integer) admin.json("$.version")).isEqualTo(2);
        // 已发布后再次发布（无论令牌是否有效）→ 409 KB-2003
        admin.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", token3));
        assertProblem(admin, 409, "SAE-KB-2003");

        // ⑦ 条款转 CURRENT；题录 PUBLISHED/EFFECTIVE，currentVersion 指向本版本
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((List<String>) admin.json("$.items[*].status")).containsExactly("CURRENT", "CURRENT");
        assertThat((List<String>) admin.json("$.items[*].clauseNo")).containsExactly("4.1", "4.2");

        admin.get("/api/kb/documents/" + docId);
        assertThat((String) admin.json("$.document.lifecycleState")).isEqualTo("PUBLISHED");
        assertThat((String) admin.json("$.document.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((Boolean) admin.json("$.document.isCustomUnverified")).isTrue();
        assertThat((String) admin.json("$.document.currentVersion.versionId")).isEqualTo(vid);
        assertThat((String) admin.json("$.document.currentVersion.versionLabel")).isEqualTo("V1.0");
        assertThat((String) admin.json("$.document.currentVersion.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((Boolean) admin.json("$.document.currentVersion.isCurrent")).isTrue();
        assertThat((Integer) admin.json("$.document.currentVersion.publishedClauseCount")).isEqualTo(2);
        assertThat((String) admin.json("$.document.currentVersion.publishedAt")).contains("+08:00");
        assertThat((String) admin.json("$.document.currentVersion.effectiveDate")).isEqualTo("2026-02-01");
        assertThat((Integer) admin.json("$.document.versionCount")).isEqualTo(1);
        assertThat((List<Object>) admin.json("$.versions")).hasSize(1);

        admin.get("/api/kb/documents");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].currentVersion.versionId")).isEqualTo(vid);
        assertThat((Integer) admin.json("$.items[0].versionCount")).isEqualTo(1);
        assertThat((Boolean) admin.json("$.items[0].isCustomUnverified")).isTrue();

        // ⑧ 切片：3 个（4.1 → 2 个，4.2 → 1 个），content 恒等于 substring，embeddingText 前缀格式固定
        List<Map<String, Object>> chunks = jdbcTemplate.queryForList("""
                SELECT clause_id, chunk_no, content, char_start, char_end, token_count, clause_no, effect_status,
                       industry_code, embedding_text
                  FROM kb_chunk WHERE standard_version_id = ? ORDER BY clause_id, chunk_no
                """, Long.parseLong(vid));
        assertThat(chunks).hasSize(3);
        Map<Long, String> texts = new HashMap<>();
        jdbcTemplate.query("SELECT id, text_content FROM kb_clause WHERE standard_version_id = ? AND deleted_at IS NULL",
                rs -> {
                    texts.put(rs.getLong("id"), rs.getString("text_content"));
                }, Long.parseLong(vid));
        int chunksOfC1 = 0;
        for (Map<String, Object> chunk : chunks) {
            long clauseId = ((Number) chunk.get("clause_id")).longValue();
            String text = texts.get(clauseId);
            int start = ((Number) chunk.get("char_start")).intValue();
            int end = ((Number) chunk.get("char_end")).intValue();
            String content = (String) chunk.get("content");
            assertThat(content).isEqualTo(text.substring(start, end));
            assertThat(((Number) chunk.get("token_count")).intValue()).isEqualTo(content.length());
            assertThat(chunk.get("effect_status")).isEqualTo("EFFECTIVE");
            assertThat(chunk.get("industry_code")).isEqualTo("WIND_POWER");
            if (String.valueOf(clauseId).equals(c1)) {
                chunksOfC1++;
                assertThat(chunk.get("clause_no")).isEqualTo("4.1");
                assertThat(((Number) chunk.get("chunk_no")).intValue()).isEqualTo(chunksOfC1);
                assertThat(content.length()).isLessThanOrEqualTo(600);
                assertThat(chunk.get("embedding_text"))
                        .isEqualTo("PUB-WIND-001 4.1 消防器材配置 [WIND_POWER] 领域:消防与应急\n" + content);
            } else {
                assertThat(String.valueOf(clauseId)).isEqualTo(c2);
                assertThat(((Number) chunk.get("chunk_no")).intValue()).isEqualTo(1);
                assertThat(chunk.get("embedding_text"))
                        .isEqualTo("PUB-WIND-001 4.2 应急演练 [WIND_POWER] 领域:消防与应急\n" + content);
            }
        }
        assertThat(chunksOfC1).isEqualTo(2);

        // ⑨ 快照：document + version + clauses[] + publishedAt + clauseCount
        String snapshotJson = jdbcTemplate.queryForObject("SELECT snapshot::text FROM standard_version WHERE id = ?",
                String.class, Long.parseLong(vid));
        Map<String, Object> snap = objectMapper.readValue(snapshotJson,
                new TypeReference<LinkedHashMap<String, Object>>() {
                });
        Map<?, ?> snapDoc = (Map<?, ?>) snap.get("document");
        assertThat(snapDoc.get("standardNo")).isEqualTo("PUB-WIND-001");
        assertThat(snapDoc.get("name")).isEqualTo("发布测试标准");
        assertThat(snapDoc.get("sourceType")).isEqualTo("CUSTOM");
        assertThat(snapDoc.get("isCustomUnverified")).isEqualTo(true);
        Map<?, ?> snapVersion = (Map<?, ?>) snap.get("version");
        assertThat(snapVersion.get("versionId")).isEqualTo(vid);
        assertThat(snapVersion.get("versionLabel")).isEqualTo("V1.0");
        assertThat(snapVersion.get("reviewerName")).isEqualTo("张三");
        assertThat(snapVersion.get("publishedNote")).isEqualTo("首次发布");
        List<?> snapClauses = (List<?>) snap.get("clauses");
        assertThat(snapClauses).hasSize(2);
        Map<?, ?> firstClause = (Map<?, ?>) snapClauses.get(0);
        assertThat(firstClause.get("clauseNo")).isEqualTo("4.1");
        assertThat(firstClause.get("title")).isEqualTo("消防器材配置");
        assertThat(firstClause.get("textHash")).isEqualTo(TextHashing.sha256Hex(text1));
        assertThat(firstClause.get("domainTags")).isEqualTo(List.of("消防与应急"));
        assertThat(snap.get("clauseCount")).isEqualTo(2);
        assertThat((String) snap.get("publishedAt")).contains("+08:00");

        assertThat(auditCount("KB_VERSION_PUBLISHED", vid)).isEqualTo(1);

        // ⑩ 发布后 ASSESSOR 可见：列表、详情、版本、条款（CURRENT）
        TestApi assessor = assessor();
        assessor.get("/api/kb/documents");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].standardNo")).isEqualTo("PUB-WIND-001");
        assertThat((String) assessor.json("$.items[0].effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((Boolean) assessor.json("$.items[0].isCustomUnverified")).isTrue();
        assertThat((String) assessor.json("$.items[0].currentVersion.versionLabel")).isEqualTo("V1.0");

        assessor.get("/api/kb/documents/" + docId);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.document.documentId")).isEqualTo(docId);
        assertThat((Boolean) assessor.json("$.document.isCustomUnverified")).isTrue();
        assertThat((List<Object>) assessor.json("$.versions")).hasSize(1);
        assertThat((Boolean) assessor.json("$.versions[0].isCustomUnverified")).isTrue();
        assertThat((Integer) assessor.json("$.versions[0].clauseCount")).isEqualTo(2);
        assertThat((Integer) assessor.json("$.versions[0].chunkCount")).isEqualTo(3);

        assessor.get("/api/kb/versions/" + vid);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((Boolean) assessor.json("$.isCurrent")).isTrue();

        assessor.get("/api/kb/versions/" + vid + "/clauses");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(2);
        assertThat((List<String>) assessor.json("$.items[*].status")).containsExactly("CURRENT", "CURRENT");
        assessor.get("/api/kb/versions/" + vid + "/clauses?keyword=应急演练");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
    }

    @Test
    void publishedVersionIsReadOnlyForAllKbWriteEndpoints() throws Exception {
        TestApi admin = admin();
        String vid = KbItSupport.createPublishedVersion(admin, "只读测试标准", "PUB-RO-001");

        admin.get("/api/kb/versions/" + vid + "/clauses");
        String clauseId = admin.json("$.items[0].clauseId");
        int clauseVersion = admin.json("$.items[0].version");
        assertThat(clauseVersion).isGreaterThanOrEqualTo(1);

        admin.patch("/api/kb/clauses/" + clauseId, Map.of("title", "改标题"), clauseVersion);
        assertProblem(admin, 409, "SAE-KB-2003");
        admin.delete("/api/kb/clauses/" + clauseId, clauseVersion);
        assertProblem(admin, 409, "SAE-KB-2003");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + clauseId + "/split", Map.of("splitAt", 1, "newClauseNo", "4.1a"), clauseVersion);
        assertProblem(admin, 409, "SAE-KB-2003");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + clauseId + "/merge", Map.of("nextClauseId", clauseId), clauseVersion);
        assertProblem(admin, 409, "SAE-KB-2003");
        admin.post("/api/kb/versions/" + vid + "/clauses",
                KbItSupport.clauseBody("4.9", "新条款", "正文内容。", null, null));
        assertProblem(admin, 409, "SAE-KB-2003");
        admin.post("/api/kb/versions/" + vid + "/apply-tags", Map.of("domainTags", List.of("新领域")));
        assertProblem(admin, 409, "SAE-KB-2003");
        admin.patch("/api/kb/versions/" + vid, Map.of("reviewerName", "李四"), 2);
        assertProblem(admin, 409, "SAE-KB-2003");
        admin.post("/api/kb/versions/" + vid + "/publish-check", null);
        assertProblem(admin, 409, "SAE-KB-2003");
        admin.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", "any"));
        assertProblem(admin, 409, "SAE-KB-2003");

        // 数据未被改动：条款标题/版本/状态保持发布时状态
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].title")).isEqualTo("条款一");
        assertThat((String) admin.json("$.items[0].status")).isEqualTo("CURRENT");
        assertThat((Integer) admin.json("$.items[0].version")).isEqualTo(clauseVersion);

        // 已发布版本仍可新建草稿版本（继续下一版）
        Map<String, Object> newVersion = new LinkedHashMap<>();
        newVersion.put("versionLabel", "V2.0");
        admin.post("/api/kb/documents/" + admin.json("$.items[0].documentId") + "/versions", newVersion);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(0);
    }

    @Test
    void newVersionBasedOnPublishedSupersedesOldVersionAndClauses() throws Exception {
        TestApi admin = admin();
        TestApi assessor = assessor();
        String docId = KbItSupport.createDocument(admin, "多版本测试标准", "PUB-MULTI-001", "CUSTOM");
        String v1 = KbItSupport.createVersion(admin, docId, "V1.0");
        Map<String, Object> c1Body = KbItSupport.clauseBody("4.1", "消防", "第一款正文。", "MANDATORY", List.of("消防与应急"));
        c1Body.put("anchors", List.of(anchor(1, 0, 6)));
        String v1c1 = KbItSupport.addClause(admin, v1, c1Body);
        String v1c2 = KbItSupport.addClause(admin, v1, KbItSupport.clauseBody("4.2", "应急", "第二款正文。", null, null));
        KbItSupport.applyTags(admin, v1, List.of("消防与应急"), true);
        KbItSupport.patchVersionInfo(admin, v1, 0, "张三", "2026-01-15", "2026-02-01");
        String t1 = KbItSupport.passingPublishToken(admin, v1);
        admin.post("/api/kb/versions/" + v1 + "/publish", Map.of("checkToken", t1, "note", "第一版"));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.version")).isEqualTo(2);
        assertThat((Integer) admin.json("$.chunkCount")).isEqualTo(2);

        // 基于已发布版本建新草稿版本：复制条款
        Map<String, Object> newVersion = new LinkedHashMap<>();
        newVersion.put("versionLabel", "V2.0");
        newVersion.put("basedOnVersionId", v1);
        newVersion.put("effectiveDate", "2027-01-01");
        admin.post("/api/kb/documents/" + docId + "/versions", newVersion);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String v2 = admin.json("$.versionId");
        assertThat((Integer) admin.json("$.versionNo")).isEqualTo(2);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("DRAFT");
        assertThat((Boolean) admin.json("$.isCurrent")).isFalse();
        assertThat((String) admin.json("$.basedOnVersionId")).isEqualTo(v1);
        assertThat((String) admin.json("$.effectiveDate")).isEqualTo("2027-01-01");
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(2);
        assertThat((String) admin.json("$.parseState")).isEqualTo("NOT_PARSED");

        // 已有草稿版本时不能再建第二个草稿
        admin.post("/api/kb/documents/" + docId + "/versions", Map.of("versionLabel", "V3.0"));
        assertProblem(admin, 409, "SAE-KB-2003");

        // 复制的条款：新 id、DRAFT、version=0、prev_clause_id 指向源条款，正文/标签/锚点/标注/哈希复制
        admin.get("/api/kb/versions/" + v2 + "/clauses");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        String v2c1 = admin.json("$.items[0].clauseId");
        assertThat(v2c1).isNotEqualTo(v1c1);
        assertThat((String) admin.json("$.items[0].clauseNo")).isEqualTo("4.1");
        assertThat((String) admin.json("$.items[0].title")).isEqualTo("消防");
        assertThat((String) admin.json("$.items[0].textContent")).isEqualTo("第一款正文。");
        assertThat((String) admin.json("$.items[0].status")).isEqualTo("DRAFT");
        assertThat((Integer) admin.json("$.items[0].version")).isEqualTo(0);
        assertThat((String) admin.json("$.items[0].mandatory")).isEqualTo("MANDATORY");
        assertThat((List<String>) admin.json("$.items[0].domainTags")).containsExactly("消防与应急");
        assertThat((List<Object>) admin.json("$.items[0].anchors")).hasSize(1);
        assertThat((String) admin.json("$.items[1].clauseId")).isNotEqualTo(v1c2);
        assertThat(jdbcTemplate.queryForObject("SELECT prev_clause_id FROM kb_clause WHERE id = ?", Long.class,
                Long.parseLong(v2c1))).isEqualTo(Long.parseLong(v1c1));
        assertThat(jdbcTemplate.queryForObject("SELECT text_hash FROM kb_clause WHERE id = ?", String.class,
                Long.parseLong(v1c1))).isEqualTo(TextHashing.sha256Hex("第一款正文。"));

        // 修改 v2 后发布
        admin.patch("/api/kb/clauses/" + v2c1, Map.of("title", "消防（修订）"), 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat(KbItSupport.applyTags(admin, v2, List.of("新领域"), true)).isEqualTo(2);
        KbItSupport.patchVersionInfo(admin, v2, 0, "李四", "2026-06-01", "2027-01-01");
        String t2 = KbItSupport.passingPublishToken(admin, v2);
        admin.post("/api/kb/versions/" + v2 + "/publish", Map.of("checkToken", t2, "note", "第二版"));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((Boolean) admin.json("$.isCurrent")).isTrue();
        assertThat((Integer) admin.json("$.chunkCount")).isEqualTo(2);

        // 旧版本自动 SUPERSEDED，旧条款 INVALID，旧切片 SUPERSEDED
        admin.get("/api/kb/versions/" + v1);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("SUPERSEDED");
        assertThat((Boolean) admin.json("$.isCurrent")).isFalse();
        assertThat((String) admin.json("$.supersededByVersionId")).isEqualTo(v2);
        assertThat(countLong("SELECT count(*) FROM kb_clause WHERE standard_version_id = ? AND status = 'INVALID' AND deleted_at IS NULL",
                Long.parseLong(v1))).isEqualTo(2);
        assertThat(countLong("SELECT count(*) FROM kb_chunk WHERE standard_version_id = ?", Long.parseLong(v1))).isEqualTo(2);
        assertThat(countLong("SELECT count(*) FROM kb_chunk WHERE standard_version_id = ? AND effect_status = 'SUPERSEDED'",
                Long.parseLong(v1))).isEqualTo(2);
        assertThat(countLong("SELECT count(*) FROM kb_clause WHERE standard_version_id = ? AND status = 'CURRENT' AND deleted_at IS NULL",
                Long.parseLong(v2))).isEqualTo(2);
        assertThat(countLong("SELECT count(*) FROM kb_chunk WHERE standard_version_id = ? AND effect_status = 'EFFECTIVE'",
                Long.parseLong(v2))).isEqualTo(2);

        // 题录当前版本切到 v2，versions 按 versionNo 倒序
        admin.get("/api/kb/documents/" + docId);
        assertThat((String) admin.json("$.document.lifecycleState")).isEqualTo("PUBLISHED");
        assertThat((String) admin.json("$.document.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((String) admin.json("$.document.currentVersion.versionId")).isEqualTo(v2);
        assertThat((String) admin.json("$.document.currentVersion.versionLabel")).isEqualTo("V2.0");
        assertThat((Integer) admin.json("$.document.versionCount")).isEqualTo(2);
        assertThat((List<String>) admin.json("$.versions[*].versionLabel")).containsExactly("V2.0", "V1.0");
        assertThat((List<String>) admin.json("$.versions[*].effectStatus")).containsExactly("EFFECTIVE", "SUPERSEDED");
        assertThat((List<Boolean>) admin.json("$.versions[*].isCurrent")).containsExactly(true, false);
        assertThat((Integer) admin.json("$.versions[0].clauseCount")).isEqualTo(2);
        assertThat((Integer) admin.json("$.versions[1].clauseCount")).isEqualTo(2);
        assertThat((Integer) admin.json("$.versions[0].chunkCount")).isEqualTo(2);
        assertThat((Integer) admin.json("$.versions[1].chunkCount")).isEqualTo(2);

        // ASSESSOR：列表当前版本为 V2.0；旧版本与旧条款仍可追溯查看（状态 INVALID）
        assessor.get("/api/kb/documents");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].currentVersion.versionLabel")).isEqualTo("V2.0");
        assessor.get("/api/kb/documents/" + docId);
        assertThat((List<String>) assessor.json("$.versions[*].effectStatus")).containsExactly("EFFECTIVE", "SUPERSEDED");
        assessor.get("/api/kb/versions/" + v1);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.effectStatus")).isEqualTo("SUPERSEDED");
        assessor.get("/api/kb/versions/" + v1 + "/clauses");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(2);
        assertThat((List<String>) assessor.json("$.items[*].status")).containsExactly("INVALID", "INVALID");
        assessor.get("/api/kb/versions/" + v2 + "/clauses");
        assertThat((List<String>) assessor.json("$.items[*].status")).containsExactly("CURRENT", "CURRENT");
    }

    @Test
    void deactivateDeprecateMarksRepealedAndHidesFromAssessorDefaultList() throws Exception {
        TestApi admin = admin();
        String vid = KbItSupport.createPublishedVersion(admin, "废止测试标准", "PUB-DEP-001");
        String docId = String.valueOf(jdbcTemplate.queryForObject(
                "SELECT id FROM standard_document WHERE standard_no = ?", Long.class, "PUB-DEP-001"));

        // 预览
        admin.post("/api/kb/versions/" + vid + "/deactivate-preview", Map.of("action", "DEPRECATE"));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.action")).isEqualTo("DEPRECATE");
        assertThat((String) admin.json("$.versionId")).isEqualTo(vid);
        assertThat((String) admin.json("$.effectStatusAfter")).isEqualTo("REPEALED");
        assertThat((Integer) admin.json("$.affectedIssues")).isEqualTo(0);
        assertThat((Integer) admin.json("$.affectedInLedger")).isEqualTo(0);
        assertThat((List<Object>) admin.json("$.sample")).isEmpty();
        assertThat((List<String>) admin.json("$.warnings")).isNotEmpty();
        String token = admin.json("$.confirmToken");
        assertThat(token).isNotBlank();
        assertThat((String) admin.json("$.expiresAt")).contains("+08:00");

        // action 缺失/非法 → KB-1004
        admin.post("/api/kb/versions/" + vid + "/deactivate-preview", Map.of());
        assertProblem(admin, 400, "SAE-KB-1004");
        admin.post("/api/kb/versions/" + vid + "/deactivate-preview", Map.of("action", "BAD"));
        assertProblem(admin, 400, "SAE-KB-1004");

        // 错误令牌 → 409 KB-2007；缺原因 → KB-1004（不消费令牌）
        admin.post("/api/kb/versions/" + vid + "/deactivate", Map.of("confirmToken", "wrong-token", "reason", "废止"));
        assertProblem(admin, 409, "SAE-KB-2007");
        admin.post("/api/kb/versions/" + vid + "/deactivate", Map.of("confirmToken", token, "reason", "  "));
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("reason");

        // 正常废止（省略 action 时取令牌里的 DEPRECATE）
        Map<String, Object> deactivate = new LinkedHashMap<>();
        deactivate.put("confirmToken", token);
        deactivate.put("reason", "标准已废止");
        admin.post("/api/kb/versions/" + vid + "/deactivate", deactivate);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.version.effectStatus")).isEqualTo("REPEALED");
        assertThat((Boolean) admin.json("$.version.isCurrent")).isFalse();
        assertThat((Object) admin.json("$.version.supersededByVersionId")).isNull();
        // create 0 → patch 1 → publish 2 → deactivate 3
        assertThat((Integer) admin.json("$.version.version")).isEqualTo(3);
        assertThat((Integer) admin.json("$.affectedIssues")).isEqualTo(0);
        assertThat((Integer) admin.json("$.affectedInLedger")).isEqualTo(0);

        // 令牌一次性：再用 → KB-2007；已停用版本再预览/停用 → KB-2003
        admin.post("/api/kb/versions/" + vid + "/deactivate", deactivate);
        assertProblem(admin, 409, "SAE-KB-2007");
        admin.post("/api/kb/versions/" + vid + "/deactivate-preview", Map.of("action", "DEPRECATE"));
        assertProblem(admin, 409, "SAE-KB-2003");

        // 数据库：条款 INVALID、切片 REPEALED、题录 DISABLED + REPEALED
        assertThat(countLong("SELECT count(*) FROM kb_clause WHERE standard_version_id = ? AND status = 'INVALID' AND deleted_at IS NULL",
                Long.parseLong(vid))).isEqualTo(1);
        assertThat(countLong("SELECT count(*) FROM kb_chunk WHERE standard_version_id = ? AND effect_status = 'REPEALED'",
                Long.parseLong(vid))).isEqualTo(1);
        Map<String, Object> docRow = jdbcTemplate.queryForMap(
                "SELECT lifecycle_state, effect_status, superseded_by_document_id FROM standard_document WHERE id = ?",
                Long.parseLong(docId));
        assertThat(docRow.get("lifecycle_state")).isEqualTo("DISABLED");
        assertThat(docRow.get("effect_status")).isEqualTo("REPEALED");
        assertThat(docRow.get("superseded_by_document_id")).isNull();

        // ADMIN 列表仍可见（含废止）；currentVersion 置空
        admin.get("/api/kb/documents");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].effectStatus")).isEqualTo("REPEALED");
        assertThat((String) admin.json("$.items[0].lifecycleState")).isEqualTo("DISABLED");
        assertThat((Object) admin.json("$.items[0].currentVersion")).isNull();
        assertThat((Integer) admin.json("$.items[0].versionCount")).isEqualTo(1);

        // ASSESSOR：默认列表不返回；includeInactive=true 可见；条款/版本仍可追溯
        TestApi assessor = assessor();
        assessor.get("/api/kb/documents");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(0);
        assertThat((List<Object>) assessor.json("$.items")).isEmpty();
        assessor.get("/api/kb/documents?includeInactive=true");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].standardNo")).isEqualTo("PUB-DEP-001");
        assertThat((String) assessor.json("$.items[0].effectStatus")).isEqualTo("REPEALED");
        assessor.get("/api/kb/documents?effectStatus=REPEALED");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);

        assessor.get("/api/kb/documents/" + docId);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.document.effectStatus")).isEqualTo("REPEALED");
        assertThat((String) assessor.json("$.versions[0].effectStatus")).isEqualTo("REPEALED");
        assessor.get("/api/kb/versions/" + vid);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Boolean) assessor.json("$.isCurrent")).isFalse();
        assessor.get("/api/kb/versions/" + vid + "/clauses");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].status")).isEqualTo("INVALID");

        assertThat(auditCount("KB_VERSION_DEACTIVATED", vid)).isEqualTo(1);
    }

    @Test
    void deactivateSupersedePointsToReplacementVersionAndValidatesToken() throws Exception {
        TestApi admin = admin();
        String docA = KbItSupport.createDocument(admin, "被替代标准", "PUB-SUP-A", "CUSTOM");
        String vA = KbItSupport.createReadyDraftVersion(admin, docA, "V1.0");
        String tA = KbItSupport.passingPublishToken(admin, vA);
        admin.post("/api/kb/versions/" + vA + "/publish", Map.of("checkToken", tA));
        assertThat(admin.response().getStatus()).isEqualTo(200);

        String docB = KbItSupport.createDocument(admin, "替代标准", "PUB-SUP-B", "OFFICIAL");
        String vB = KbItSupport.createReadyDraftVersion(admin, docB, "V1.0");
        String tB = KbItSupport.passingPublishToken(admin, vB);
        admin.post("/api/kb/versions/" + vB + "/publish", Map.of("checkToken", tB));
        assertThat(admin.response().getStatus()).isEqualTo(200);

        String docC = KbItSupport.createDocument(admin, "草稿标准", "PUB-SUP-C", "CUSTOM");
        String vC = KbItSupport.createVersion(admin, docC, "V1.0");

        // SUPERSEDE 预览校验：缺目标 / 自身 / 非生效 / 不存在 → KB-1004 fieldError supersededByVersionId
        admin.post("/api/kb/versions/" + vA + "/deactivate-preview", Map.of("action", "SUPERSEDE"));
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("supersededByVersionId");
        admin.post("/api/kb/versions/" + vA + "/deactivate-preview",
                Map.of("action", "SUPERSEDE", "supersededByVersionId", vA));
        assertProblem(admin, 400, "SAE-KB-1004");
        admin.post("/api/kb/versions/" + vA + "/deactivate-preview",
                Map.of("action", "SUPERSEDE", "supersededByVersionId", vC));
        assertProblem(admin, 400, "SAE-KB-1004");
        admin.post("/api/kb/versions/" + vA + "/deactivate-preview",
                Map.of("action", "SUPERSEDE", "supersededByVersionId", "999999"));
        assertProblem(admin, 400, "SAE-KB-1004");

        // DEPRECATE 忽略多余的 supersededByVersionId
        admin.post("/api/kb/versions/" + vA + "/deactivate-preview",
                Map.of("action", "DEPRECATE", "supersededByVersionId", vB));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.action")).isEqualTo("DEPRECATE");
        String deprecateToken = admin.json("$.confirmToken");

        // 令牌与请求动作不一致 → KB-2007（令牌被消费）
        Map<String, Object> mismatch = new LinkedHashMap<>();
        mismatch.put("confirmToken", deprecateToken);
        mismatch.put("reason", "被替代");
        mismatch.put("action", "SUPERSEDE");
        mismatch.put("supersededByVersionId", vB);
        admin.post("/api/kb/versions/" + vA + "/deactivate", mismatch);
        assertProblem(admin, 409, "SAE-KB-2007");

        // 预览 SUPERSEDE（目标 vB）
        admin.post("/api/kb/versions/" + vA + "/deactivate-preview",
                Map.of("action", "SUPERSEDE", "supersededByVersionId", vB));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.action")).isEqualTo("SUPERSEDE");
        assertThat((String) admin.json("$.effectStatusAfter")).isEqualTo("SUPERSEDED");
        String supersedeToken = admin.json("$.confirmToken");

        // 请求里的目标与令牌不一致 → KB-2007
        Map<String, Object> wrongTarget = new LinkedHashMap<>();
        wrongTarget.put("confirmToken", supersedeToken);
        wrongTarget.put("reason", "被替代");
        wrongTarget.put("supersededByVersionId", vA);
        admin.post("/api/kb/versions/" + vA + "/deactivate", wrongTarget);
        assertProblem(admin, 409, "SAE-KB-2007");

        // 重新预览后，省略 action/target 走令牌记录的 SUPERSEDE/vB
        admin.post("/api/kb/versions/" + vA + "/deactivate-preview",
                Map.of("action", "SUPERSEDE", "supersededByVersionId", vB));
        String token2 = admin.json("$.confirmToken");
        Map<String, Object> deactivate = new LinkedHashMap<>();
        deactivate.put("confirmToken", token2);
        deactivate.put("reason", "被新标准替代");
        admin.post("/api/kb/versions/" + vA + "/deactivate", deactivate);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.version.effectStatus")).isEqualTo("SUPERSEDED");
        assertThat((Boolean) admin.json("$.version.isCurrent")).isFalse();
        assertThat((String) admin.json("$.version.supersededByVersionId")).isEqualTo(vB);

        // 数据库：文档 A DISABLED + SUPERSEDED + superseded_by_document_id = docB；条款 INVALID、切片 SUPERSEDED
        Map<String, Object> docRow = jdbcTemplate.queryForMap(
                "SELECT lifecycle_state, effect_status, superseded_by_document_id FROM standard_document WHERE id = ?",
                Long.parseLong(docA));
        assertThat(docRow.get("lifecycle_state")).isEqualTo("DISABLED");
        assertThat(docRow.get("effect_status")).isEqualTo("SUPERSEDED");
        assertThat(docRow.get("superseded_by_document_id")).isEqualTo(Long.parseLong(docB));
        assertThat(countLong("SELECT count(*) FROM kb_clause WHERE standard_version_id = ? AND status = 'INVALID' AND deleted_at IS NULL",
                Long.parseLong(vA))).isEqualTo(1);
        assertThat(countLong("SELECT count(*) FROM kb_chunk WHERE standard_version_id = ? AND effect_status = 'SUPERSEDED'",
                Long.parseLong(vA))).isEqualTo(1);

        // ASSESSOR：默认只看到 B；includeInactive=true 看到 A 与 B；草稿 C 永不可见
        TestApi assessor = assessor();
        assessor.get("/api/kb/documents");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].standardNo")).isEqualTo("PUB-SUP-B");
        assertThat((Boolean) assessor.json("$.items[0].isCustomUnverified")).isFalse();
        assessor.get("/api/kb/documents?includeInactive=true");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(2);
        assessor.get("/api/kb/documents?includeInactive=true&keyword=草稿标准");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(0);
        assessor.get("/api/kb/documents/" + docA);
        assertThat((String) assessor.json("$.versions[0].effectStatus")).isEqualTo("SUPERSEDED");
        assertThat((String) assessor.json("$.versions[0].supersededByVersionId")).isEqualTo(vB);
    }

    @Test
    void reindexJobRebuildsChunksForEffectiveVersion() throws Exception {
        TestApi admin = admin();
        String vid = KbItSupport.createPublishedVersion(admin, "重建切片测试标准", "PUB-REINDEX-001");

        admin.post("/api/kb/versions/" + vid + "/reindex", null);
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String jobId = admin.json("$.jobId");
        assertThat((String) admin.json("$.type")).isEqualTo("KB_REINDEX");
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("SUCCEEDED");
        assertThat((String) admin.json("$.result.versionId")).isEqualTo(vid);
        assertThat((Integer) admin.json("$.result.clauseCount")).isEqualTo(1);
        assertThat((Integer) admin.json("$.result.chunkCount")).isEqualTo(1);
        String indexVersion = admin.json("$.result.indexVersion");
        assertThat(indexVersion).startsWith("kb-" + vid + "-");

        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.indexVersion")).isEqualTo(indexVersion);
        assertThat((Integer) admin.json("$.chunkCount")).isEqualTo(1);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("EFFECTIVE");

        String content = jdbcTemplate.queryForObject(
                "SELECT content FROM kb_chunk WHERE standard_version_id = ?", String.class, Long.parseLong(vid));
        assertThat(content).isEqualTo("应配置灭火器并定期检查。");

        // 把切片内容弄脏后重建：应从条款正文重新切分（旧切片物理删除）
        jdbcTemplate.update("UPDATE kb_chunk SET content = 'STALE', embedding_text = 'STALE' WHERE standard_version_id = ?",
                Long.parseLong(vid));
        admin.post("/api/kb/versions/" + vid + "/reindex", null);
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String secondJob = admin.json("$.jobId");
        assertThat(awaitJob(admin, secondJob, 15_000)).isEqualTo("SUCCEEDED");
        assertThat(countLong("SELECT count(*) FROM kb_chunk WHERE standard_version_id = ? AND content = 'STALE'",
                Long.parseLong(vid))).isZero();
        String rebuilt = jdbcTemplate.queryForObject(
                "SELECT content FROM kb_chunk WHERE standard_version_id = ?", String.class, Long.parseLong(vid));
        assertThat(rebuilt).isEqualTo("应配置灭火器并定期检查。");
        String embeddingText = jdbcTemplate.queryForObject(
                "SELECT embedding_text FROM kb_chunk WHERE standard_version_id = ?", String.class, Long.parseLong(vid));
        assertThat(embeddingText).isEqualTo("PUB-REINDEX-001 4.1 条款一 [WIND_POWER] 领域:消防与应急\n应配置灭火器并定期检查。");
        assertThat(auditCount("KB_VERSION_REINDEXED", vid)).isEqualTo(2);

        // 草稿版本不可重建；不存在的版本 404；ASSESSOR 403
        String draftDoc = KbItSupport.createDocument(admin, "草稿重建标准", "PUB-REINDEX-DRAFT", "CUSTOM");
        String draftVid = KbItSupport.createVersion(admin, draftDoc, "V1.0");
        admin.post("/api/kb/versions/" + draftVid + "/reindex", null);
        assertProblem(admin, 409, "SAE-KB-2003");
        admin.post("/api/kb/versions/999999/reindex", null);
        assertProblem(admin, 404, "SAE-KB-2001");
        TestApi assessor = assessor();
        assessor.post("/api/kb/versions/" + vid + "/reindex", null);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        Long jobs = countLong("SELECT count(*) FROM job WHERE job_type = 'KB_REINDEX'");
        assertThat(jobs).isEqualTo(2);
    }

    @Test
    void createVersionValidatesBasedOnVersion() throws Exception {
        TestApi admin = admin();
        String docA = KbItSupport.createDocument(admin, "依据版本源标准", "PUB-BASED-A", "CUSTOM");
        String vA = KbItSupport.createReadyDraftVersion(admin, docA, "V1.0");
        String token = KbItSupport.passingPublishToken(admin, vA);
        admin.post("/api/kb/versions/" + vA + "/publish", Map.of("checkToken", token));
        assertThat(admin.response().getStatus()).isEqualTo(200);

        String docB = KbItSupport.createDocument(admin, "依据版本目标标准", "PUB-BASED-B", "CUSTOM");
        Map<String, Object> basedOn = new LinkedHashMap<>();
        basedOn.put("versionLabel", "V2.0");

        // 别的题录的版本不能作为依据
        basedOn.put("basedOnVersionId", vA);
        admin.post("/api/kb/documents/" + docB + "/versions", basedOn);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("basedOnVersionId");

        // 不存在 / 非数字
        basedOn.put("basedOnVersionId", "999999");
        admin.post("/api/kb/documents/" + docB + "/versions", basedOn);
        assertProblem(admin, 400, "SAE-KB-1004");
        basedOn.put("basedOnVersionId", "abc");
        admin.post("/api/kb/documents/" + docB + "/versions", basedOn);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat(countLong("SELECT count(*) FROM standard_version v JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'PUB-BASED-B'")).isZero();

        // 合法：同题录基于已发布版本建新草稿版本（复制条款）；版本标识重复 → KB-1002
        Map<String, Object> ok = new LinkedHashMap<>();
        ok.put("versionLabel", "V2.0");
        ok.put("basedOnVersionId", vA);
        admin.post("/api/kb/documents/" + docA + "/versions", ok);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((Integer) admin.json("$.versionNo")).isEqualTo(2);
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(1);
        assertThat((String) admin.json("$.basedOnVersionId")).isEqualTo(vA);
        assertThat((String) admin.json("$.effectiveDate")).isEqualTo("2026-02-01");

        // 发布 v2 后，旧 v1 标识可复用：再建草稿 V1.0 允许（唯一索引仅约束未删除版本）
        String v2 = admin.json("$.versionId");
        KbItSupport.patchVersionInfo(admin, v2, 0, "李四", "2026-06-01", "2026-07-01");
        String t2 = KbItSupport.passingPublishToken(admin, v2);
        admin.post("/api/kb/versions/" + v2 + "/publish", Map.of("checkToken", t2));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((String) admin.json("$.supersededByVersionId")).isNull();
        // v1 被 v2 替代
        admin.get("/api/kb/versions/" + vA);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("SUPERSEDED");
        assertThat((String) admin.json("$.supersededByVersionId")).isEqualTo(v2);
    }
}
