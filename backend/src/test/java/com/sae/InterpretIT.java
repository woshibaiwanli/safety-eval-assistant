package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.retrieval.support.RetrievalItBase;
import com.sae.support.TestApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * F2 条款解读与笔记集成测试（m4-spec §7，走真实 STUB 网关与演示数据）：
 * 结构齐全、引用为条款原文子串、档案差异、通用版、入参校验/404/401、笔记与审计、AI 调用记录。
 */
class InterpretIT extends RetrievalItBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String clauseIdOf(String clauseNo) {
        Long id = jdbcTemplate.queryForObject("""
                SELECT k.id FROM kb_clause k
                JOIN standard_document d ON d.id = k.document_id
                WHERE k.clause_no = ? AND d.standard_no = ? AND k.deleted_at IS NULL LIMIT 1
                """, Long.class, clauseNo, DEMO_STANDARD_NO);
        if (id == null) {
            throw new AssertionError("演示条款不存在：" + clauseNo);
        }
        return String.valueOf(id);
    }

    private String demoProjectId() {
        Long id = jdbcTemplate.queryForObject("SELECT id FROM project WHERE code = 'SYN-WIND-001' LIMIT 1", Long.class);
        if (id == null) {
            throw new AssertionError("演示项目不存在");
        }
        return String.valueOf(id);
    }

    private String clauseTextOf(String clauseId) {
        return jdbcTemplate.queryForObject("SELECT text_content FROM kb_clause WHERE id = ?", String.class,
                Long.parseLong(clauseId));
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "").replace("\u3000", "");
    }

    // ------------------------------------------------------------------ ① 主流程（有档案）

    @Test
    void interpretWithProfileReturnsStructuredDraft() throws Exception {
        TestApi admin = admin();
        importDemo(admin);
        String clauseId = clauseIdOf("SYN-LXFD-04-001");
        String projectId = demoProjectId();

        admin.post("/api/ai/clause-interpret", Map.of("clauseId", clauseId, "projectId", projectId));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat(admin.response().getContentType()).contains("application/json");

        // 条款块
        assertThat((String) admin.json("$.clause.clauseId")).isEqualTo(clauseId);
        assertThat((String) admin.json("$.clause.clauseNo")).isEqualTo("SYN-LXFD-04-001");
        assertThat((String) admin.json("$.clause.title")).isEqualTo("风机机舱灭火器配置与检查");
        assertThat((String) admin.json("$.clause.standardNo")).isEqualTo("SYN-LXFD-2026");
        assertThat((String) admin.json("$.clause.versionLabel")).isEqualTo("V1.0（合成）");
        assertThat((String) admin.json("$.clause.effectStatus")).isEqualTo("EFFECTIVE");
        assertThat((String) admin.json("$.clause.effectiveDate")).isEqualTo("2026-02-01");
        assertThat((String) admin.json("$.clause.publishedAt")).contains("+08:00");
        assertThat((String) admin.json("$.clause.mandatory")).isEqualTo("MANDATORY");
        assertThat((Boolean) admin.json("$.clause.isCustomUnverified")).isTrue();
        String clauseText = clauseTextOf(clauseId);
        assertThat((String) admin.json("$.clause.quote")).isEqualTo(clauseText);
        assertThat((List<?>) admin.json("$.clause.anchors")).isNotEmpty();

        // 档案块（有档案 → 非通用版）
        assertThat((Boolean) admin.json("$.genericVersion")).isFalse();
        assertThat((String) admin.json("$.profile.projectId")).isEqualTo(projectId);
        assertThat((String) admin.json("$.profile.companyName")).isEqualTo("示范陆上风电场（合成）");
        assertThat((String) admin.json("$.profile.profileId")).isNotBlank();

        // 解读块
        assertThat((String) admin.json("$.interpretation.applicableScope")).isNotBlank();
        List<Map<String, Object>> points = admin.json("$.interpretation.requirementPoints");
        assertThat(points).isNotEmpty();
        boolean anyOriginal = false;
        for (Map<String, Object> point : points) {
            assertThat(point.get("anchor")).isNull();
            if ("ORIGINAL".equals(point.get("sourceLabel"))) {
                anyOriginal = true;
                assertThat(normalize((String) point.get("quote"))).isNotEmpty();
                assertThat(normalize(clauseText)).contains(normalize((String) point.get("quote")));
            } else {
                assertThat(point.get("sourceLabel")).isEqualTo("INFERENCE");
            }
        }
        assertThat(anyOriginal).isTrue();
        List<String> types = admin.json("$.interpretation.checklist[*].type");
        assertThat(types).contains("DOCUMENT", "SITE", "PERSON");
        List<String> sources = admin.json("$.interpretation.commonIssues[*].source");
        assertThat(sources).contains("RULE_KB", "AI_INFERENCE");
        assertThat((List<?>) admin.json("$.interpretation.responsibilities")).isNotEmpty();
        List<String> uncertainties = admin.json("$.interpretation.uncertainties");
        assertThat(uncertainties).isNotEmpty();

        // 关联规则（演示库 R-FIRE-001 关联本条款）
        List<String> ruleCodes = admin.json("$.linkedRules[*].ruleCode");
        assertThat(ruleCodes).contains("R-FIRE-001");
        assertThat((String) admin.json("$.linkedRules[0].ruleVersion")).isEqualTo("V1");

        // AI 信封
        assertThat((String) admin.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat((String) admin.json("$.ai.purpose")).isEqualTo("F2_INTERPRET");
        assertThat((String) admin.json("$.ai.promptVersion")).isEqualTo("f2-interpret@v1");
        assertThat((String) admin.json("$.ai.aiCallId")).isNotBlank();
        assertThat((String) admin.json("$.ai.confidence")).isEqualTo("MEDIUM");
        assertThat((List<?>) admin.json("$.ai.citations")).hasSize(1);
        assertThat((String) admin.json("$.ai.citations[0].quote")).isEqualTo(clauseText);
        assertThat((String) admin.json("$.ai.citations[0].statusAtCitation")).isEqualTo("EFFECTIVE");
        assertThat((Boolean) admin.json("$.ai.degraded")).isFalse();
        assertThat((Object) admin.json("$.ai.degradeReason")).isNull();
        List<String> warningCodes = admin.json("$.ai.warnings[*].code");
        assertThat(warningCodes).contains("CUSTOM_UNVERIFIED");

        // 响应不含 score/points/deduction 数值字段
        assertThat(admin.body()).doesNotContain("\"score\":").doesNotContain("\"points\":")
                .doesNotContain("\"deduction\":");
    }

    // ------------------------------------------------------------------ ② 档案差异

    @Test
    void differentProfileProducesVisibleDifference() throws Exception {
        TestApi admin = admin();
        importDemo(admin);
        String clauseId = clauseIdOf("SYN-LXFD-04-001");

        admin.post("/api/ai/clause-interpret", Map.of("clauseId", clauseId, "projectId", demoProjectId()));
        String firstBody = admin.body();

        // 新建第二个项目 + 企业档案（火电）
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("name", "某火电厂 2026 年度安全评估");
        project.put("code", "TF-2026-01");
        project.put("industry", "THERMAL_POWER");
        project.put("startDate", "2026-01-01");
        project.put("endDate", "2026-12-31");
        admin.post("/api/projects", project);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String projectId2 = admin.json("$.id");

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("companyName", "某火电厂（合成）");
        profile.put("industry", "THERMAL_POWER");
        profile.put("businessTypes", List.of("燃煤发电"));
        profile.put("posts", List.of("锅炉专工", "汽轮机专工"));
        profile.put("equipments", List.of("锅炉", "汽轮机", "磨煤机"));
        profile.put("systemElements", List.of("消防安全管理制度"));
        profile.put("remark", "合成演示档案");
        admin.put("/api/projects/" + projectId2 + "/enterprise-profile", profile, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        admin.post("/api/ai/clause-interpret", Map.of("clauseId", clauseId, "projectId", projectId2));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        String secondBody = admin.body();

        assertThat((String) admin.json("$.profile.companyName")).isEqualTo("某火电厂（合成）");
        assertThat((String) admin.json("$.profile.industry")).isEqualTo("THERMAL_POWER");

        // 核查清单/责任建议/待补充信息至少一处可见差异
        List<String> firstChecklist = adminJsonList(firstBody, "$.interpretation.checklist[*].judgment");
        List<String> secondChecklist = adminJsonList(secondBody, "$.interpretation.checklist[*].judgment");
        List<String> firstResp = adminJsonList(firstBody, "$.interpretation.responsibilities[*].reason");
        List<String> secondResp = adminJsonList(secondBody, "$.interpretation.responsibilities[*].reason");
        List<String> firstUnc = adminJsonList(firstBody, "$.interpretation.uncertainties");
        List<String> secondUnc = adminJsonList(secondBody, "$.interpretation.uncertainties");
        assertThat(secondChecklist).isNotEqualTo(firstChecklist);
        assertThat(secondResp).isNotEqualTo(firstResp);
        assertThat(secondUnc).isNotEqualTo(firstUnc);
        assertThat(String.join("\n", secondChecklist)).contains("某火电厂");
        assertThat(String.join("\n", secondUnc)).doesNotContain("示范陆上风电场");
    }

    // ------------------------------------------------------------------ ③ 无档案 → 通用版

    @Test
    void withoutProjectReturnsGenericVersion() throws Exception {
        TestApi admin = admin();
        importDemo(admin);
        String clauseId = clauseIdOf("SYN-LXFD-04-001");

        admin.post("/api/ai/clause-interpret", Map.of("clauseId", clauseId));
        assertThat(admin.response().getStatus()).isEqualTo(200);

        assertThat((Boolean) admin.json("$.genericVersion")).isTrue();
        assertThat((Object) admin.json("$.profile")).isNull();
        List<String> warningCodes = admin.json("$.ai.warnings[*].code");
        assertThat(warningCodes).contains("GENERIC_VERSION");
        List<String> uncertainties = admin.json("$.interpretation.uncertainties");
        assertThat(uncertainties).anyMatch(text -> text.contains("通用版"));
        // 不编造企业名
        assertThat(admin.body()).doesNotContain("示范陆上风电场").doesNotContain("某火电厂");
        assertThat((String) admin.json("$.ai.aiStatus")).isEqualTo("GENERATED_DRAFT");
    }

    // ------------------------------------------------------------------ ④ 入参校验 / 404 / 401

    @Test
    void validationAndNotFoundErrors() throws Exception {
        TestApi admin = admin();
        importDemo(admin);

        // clauseId 不存在 → 404 SAE-INT-2001
        admin.post("/api/ai/clause-interpret", Map.of("clauseId", "999999"));
        assertProblem(admin, 404, "SAE-INT-2001");
        assertThat(admin.body()).contains("条款不存在或不可解读");

        // clauseId 非数字 → 400 SAE-INT-1001（fieldErrors 定位）
        admin.post("/api/ai/clause-interpret", Map.of("clauseId", "abc"));
        assertProblem(admin, 400, "SAE-INT-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("clauseId");

        // supplement 501 字 → 400
        admin.post("/api/ai/clause-interpret", Map.of("clauseId", clauseIdOf("SYN-LXFD-04-001"),
                "supplement", "长".repeat(501)));
        assertProblem(admin, 400, "SAE-INT-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("supplement");

        // 项目不存在 → 404
        admin.post("/api/ai/clause-interpret", Map.of("clauseId", clauseIdOf("SYN-LXFD-04-001"),
                "projectId", "999999"));
        assertProblem(admin, 404, "SAE-INT-2001");
        assertThat(admin.body()).contains("项目不存在");

        // 未登录 → 401 SAE-AUTH-3001
        TestApi anonymous = newApi();
        anonymous.post("/api/ai/clause-interpret", Map.of("clauseId", "1"));
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }

    // ------------------------------------------------------------------ ⑤ 笔记

    @Test
    void notesCreateListFilterAndAudit() throws Exception {
        TestApi admin = admin();
        TestApi assessor = assessor();
        importDemo(admin);
        String clauseId = clauseIdOf("SYN-LXFD-04-001");
        String projectId = demoProjectId();

        admin.post("/api/interpret/notes", Map.of("projectId", projectId, "clauseId", clauseId,
                "content", "机舱灭火器检查要点：压力表外观与检定有效期"));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String noteId1 = admin.json("$.noteId");
        assertThat((String) admin.json("$.createdAt")).contains("+08:00");

        assessor.post("/api/interpret/notes", Map.of("projectId", projectId, "clauseId", clauseId,
                "content", "评估员备注：现场核查时重点看固定装置"));
        assertThat(assessor.response().getStatus()).isEqualTo(201);

        // 列表按 projectId + clauseId 过滤可见（ADMIN 默认全部）
        admin.get("/api/interpret/notes?projectId=" + projectId + "&clauseId=" + clauseId);
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((String) admin.json("$.items[0].clauseId")).isEqualTo(clauseId);
        assertThat((String) admin.json("$.items[0].projectId")).isEqualTo(projectId);
        assertThat((Boolean) admin.json("$.items[0].generic")).isFalse();
        assertThat((String) admin.json("$.items[0].promptVersion")).isEqualTo("f2-interpret@v1");
        assertThat((String) admin.json("$.items[0].standardVersionId")).isNotBlank();

        // mine=true 只看自己
        assessor.get("/api/interpret/notes?mine=true");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        String assessorUserId = jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = ?", String.class, ASSESSOR_USERNAME);
        assertThat((String) assessor.json("$.items[0].createdBy")).isEqualTo(assessorUserId);
        admin.get("/api/interpret/notes?mine=true");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);

        // 详情
        admin.get("/api/interpret/notes/" + noteId1);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.noteId")).isEqualTo(noteId1);
        admin.get("/api/interpret/notes/999999");
        assertProblem(admin, 404, "SAE-INT-2001");

        // content 校验：空白 / 超 5000 字 → 400 SAE-INT-1001
        assessor.post("/api/interpret/notes", Map.of("clauseId", clauseId, "content", "   "));
        assertProblem(assessor, 400, "SAE-INT-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("content");
        assessor.post("/api/interpret/notes", Map.of("clauseId", clauseId, "content", "字".repeat(5001)));
        assertProblem(assessor, 400, "SAE-INT-1001");

        // 不存在的条款 / 项目 → 404 SAE-INT-2001
        assessor.post("/api/interpret/notes", Map.of("clauseId", "999999", "content", "内容"));
        assertProblem(assessor, 404, "SAE-INT-2001");
        assessor.post("/api/interpret/notes", Map.of("projectId", "999999", "clauseId", clauseId,
                "content", "内容"));
        assertProblem(assessor, 404, "SAE-INT-2001");

        // 审计含 INTERPRET_NOTE_CREATED（仅 ADMIN）
        admin.get("/api/audit-events?eventType=INTERPRET_NOTE_CREATED&pageSize=10");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isGreaterThanOrEqualTo(2);
        List<String> types = admin.json("$.items[*].eventType");
        assertThat(types).allMatch("INTERPRET_NOTE_CREATED"::equals);
    }

    // ------------------------------------------------------------------ ⑥ AI 调用记录

    @Test
    void interpretWritesAiCallLogVisibleViaCallsEndpoint() throws Exception {
        TestApi admin = admin();
        importDemo(admin);
        String clauseId = clauseIdOf("SYN-LXFD-04-001");

        admin.post("/api/ai/clause-interpret", Map.of("clauseId", clauseId));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        String aiCallId = admin.json("$.ai.aiCallId");
        assertThat(aiCallId).isNotBlank();

        admin.get("/api/ai/calls?purpose=F2_INTERPRET&pageSize=10");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isGreaterThanOrEqualTo(1);
        assertThat((List<String>) admin.json("$.items[*].aiCallId")).contains(aiCallId);
        assertThat((String) admin.json("$.items[0].purpose")).isEqualTo("F2_INTERPRET");
        assertThat((String) admin.json("$.items[0].promptKey")).isEqualTo("f2-interpret");
        assertThat((String) admin.json("$.items[0].status")).isEqualTo("SUCCEEDED");
    }

    // ------------------------------------------------------------------ 小工具

    /** 用 JsonPath 从任意响应体里抽取字符串列表（避免 TestApi 绑定“最后一次响应”）。 */
    private List<String> adminJsonList(String body, String path) {
        List<String> values = new ArrayList<>();
        Object raw = com.jayway.jsonpath.JsonPath.read(body, path);
        if (raw instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                values.add(item == null ? null : String.valueOf(item));
            }
        } else if (raw != null) {
            values.add(String.valueOf(raw));
        }
        return values;
    }
}
