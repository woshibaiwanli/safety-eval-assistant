package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.support.FakeIssuePortConfig;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * F4-1 单条整改集成测试（m5-spec §B4）：走 STUB 网关（确定性模板策略）。
 *
 * <p>issue 模块并行开发中，{@code IssueReadPort} 无真实实现 —— 本类 @Import(FakeIssuePortConfig)
 * 提供 @Primary 的 fake（只在本类生效，不污染共享上下文），问题单/项目/演示标准用 jdbcTemplate
 * 直插最小数据；条款演示库标志（is_custom_unverified）经 standard_document/standard_version/kb_clause
 * 链插入，供导出「演示数据」标识使用。</p>
 *
 * <p>覆盖：生成 LIVE 与 DRAFT_REFERENCE 两态 / 未确认显式 LIVE 400 / 重复生成 409 /
 * PATCH 产生 v2 与版本历史 + 乐观锁 409 / 导出头与 docx 可被 POI 重新打开且含标识文案 /
 * VOIDED 导出 409 / 越权 404 / 未登录 401 / 列表非 ADMIN 强制 mine / 审计落痕。</p>
 */
@Import(FakeIssuePortConfig.class)
class RemediationIT extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ------------------------------------------------------------------ 数据准备

    /** 插入最小项目（含企业档案），返回项目 id。 */
    private long insertProject(String code, long createdBy) {
        Long profileId = jdbcTemplate.queryForObject(
                "INSERT INTO enterprise_profile (company_name) VALUES ('演示风电企业') RETURNING id", Long.class);
        Long projectId = jdbcTemplate.queryForObject("""
                INSERT INTO project (name, code, industry, enterprise_profile_id, created_by)
                VALUES ('演示整改项目', ?, '风电', ?, ?) RETURNING id
                """, Long.class, code, profileId, createdBy);
        return projectId;
    }

    /** 查单个 id（不存在返回 null；queryForObject 空结果会抛异常，不能直接用）。 */
    private Long findId(String sql, Object... args) {
        var rows = jdbcTemplate.queryForList(sql, Long.class, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 插入演示标准链（source_type=CUSTOM → is_custom_unverified=true），返回 kb_clause id（同一用例内幂等复用）。 */
    private long insertDemoClause() {
        Long docId = findId("SELECT id FROM standard_document WHERE standard_no = 'SYN-REM-2026' AND deleted_at IS NULL");
        if (docId == null) {
            docId = jdbcTemplate.queryForObject("""
                    INSERT INTO standard_document (name, standard_no, source_type, is_custom_unverified,
                                                   lifecycle_state, effect_status)
                    VALUES ('合成风电安全标准', 'SYN-REM-2026', 'CUSTOM', true, 'PUBLISHED', 'EFFECTIVE')
                    RETURNING id
                    """, Long.class);
        }
        Long versionId = findId("SELECT id FROM standard_version WHERE document_id = ? AND version_label = 'V1.0'",
                docId);
        if (versionId == null) {
            versionId = jdbcTemplate.queryForObject("""
                    INSERT INTO standard_version (document_id, version_label, version_no, effect_status,
                                                  is_current, is_custom_unverified)
                    VALUES (?, 'V1.0', 1, 'EFFECTIVE', true, true) RETURNING id
                    """, Long.class, docId);
        }
        Long clauseId = findId(
                "SELECT id FROM kb_clause WHERE document_id = ? AND clause_no = 'SYN-REM-04-001'", docId);
        if (clauseId == null) {
            clauseId = jdbcTemplate.queryForObject("""
                    INSERT INTO kb_clause (standard_version_id, document_id, clause_no, title, text_content, text_hash)
                    VALUES (?, ?, 'SYN-REM-04-001', '风机机舱灭火器配置与检查',
                            '机舱内灭火器应每月检查一次压力表并留存记录。', 'deadbeefdeadbeef')
                    RETURNING id
                    """, Long.class, versionId, docId);
        }
        return clauseId;
    }

    /** 插入最小问题单（条款/规则信息放在 rule_snapshot JSON，供 fake IssueReadPort 读取）。 */
    private long insertIssue(long projectId, long createdBy, String state, String evidenceStatus,
                             BigDecimal points) {
        Long clauseId = insertDemoClause();
        String ruleSnapshot = """
                {"ruleLevel":"SEVERE","ruleSummary":"固定分 1 分/项，单条上限 2 分",
                 "clauseNo":"SYN-REM-04-001","clauseTitle":"风机机舱灭火器配置与检查",
                 "clauseExcerpt":"机舱内灭火器应每月检查一次压力表并留存记录。"}
                """;
        String slots = """
                {"location":{"value":"风机机舱","source":"USER_INPUT"},
                 "object":{"value":"灭火器","source":"USER_INPUT"},
                 "defect":{"value":"压力表超压","source":"USER_INPUT"}}
                """;
        Long issueId = jdbcTemplate.queryForObject("""
                INSERT INTO issue (project_id, state, evidence_status, input_text, slots, followups,
                                   normalized_text, clause_id, rule_code, rule_snapshot,
                                   quantity, unit, points, points_state, created_by)
                VALUES (?, ?, ?, '风机机舱里有两具灭火器压力表超压了。', ?::jsonb, '[]'::jsonb,
                        '2026-12-31 检查发现，风机机舱内灭火器共 2 具压力表超压。', ?, 'R-FIRE-001', ?::jsonb,
                        2, 'PER_ITEM', ?, 'CALCULATED', ?)
                RETURNING id
                """, Long.class, projectId, state, evidenceStatus, slots, clauseId, ruleSnapshot,
                points, createdBy);
        return issueId;
    }

    private long userIdOf(String username) {
        return jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class, username);
    }

    private String remediationIdOf(long issueId) {
        return String.valueOf(jdbcTemplate.queryForObject(
                "SELECT id FROM remediation WHERE issue_id = ? AND deleted_at IS NULL", Long.class, issueId));
    }

    /** 断言 docx 全文包含指定文案。 */
    private static String docxText(byte[] bytes) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder sb = new StringBuilder();
            doc.getParagraphs().forEach(p -> sb.append(p.getText()).append('\n'));
            doc.getTables().forEach(t -> t.getRows().forEach(r ->
                    r.getTableCells().forEach(c -> sb.append(c.getText()).append('\n'))));
            doc.getFooterList().forEach(f -> f.getParagraphs().forEach(p -> sb.append(p.getText()).append('\n')));
            return sb.toString();
        }
    }

    // ------------------------------------------------------------------ ① 生成（LIVE / DRAFT_REFERENCE）

    @Test
    void generatesLiveRemediationForConfirmedIssue() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-LIVE", uid);
        long issueId = insertIssue(projectId, uid, "CONFIRMED", "PENDING_EVIDENCE", new BigDecimal("2.00"));

        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        assertThat(assessor.response().getStatus()).isEqualTo(201);
        assertThat((String) assessor.json("$.mode")).isEqualTo("LIVE");
        assertThat((Boolean) assessor.json("$.draftReference")).isFalse();
        assertThat((String) assessor.json("$.issueId")).isEqualTo(String.valueOf(issueId));
        assertThat((String) assessor.json("$.projectId")).isEqualTo(String.valueOf(projectId));
        assertThat((String) assessor.json("$.issue.state")).isEqualTo("CONFIRMED");
        assertThat((String) assessor.json("$.issue.normalizedText")).contains("压力表超压");
        assertThat((String) assessor.json("$.issue.clauseNo")).isEqualTo("SYN-REM-04-001");
        assertThat((String) assessor.json("$.issue.ruleCode")).isEqualTo("R-FIRE-001");
        assertThat((String) assessor.json("$.issue.severity")).isEqualTo("SEVERE");
        assertThat(((Number) assessor.json("$.issue.points")).doubleValue()).isEqualTo(2.0);
        assertThat((String) assessor.json("$.aiCallId")).isNotBlank();
        assertThat((String) assessor.json("$.promptVersion")).isNotBlank();
        assertThat((String) assessor.json("$.modelId")).isNotBlank();
        // SEVERE → 有附加措施；纠正 2 条、预防 3 条（STUB 确定性）
        assertThat((Integer) assessor.json("$.currentVersion")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.version")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.versions.length()")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.corrective.length()")).isEqualTo(2);
        assertThat((Integer) assessor.json("$.preventive.length()")).isEqualTo(3);
        assertThat((Integer) assessor.json("$.extraMeasures.length()")).isEqualTo(2);
        // 审计落痕
        Long audits = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM audit_event
                WHERE event_type = 'REMEDIATION_GENERATED' AND target_id = ?
                """, Long.class, String.valueOf(issueId));
        assertThat(audits).isEqualTo(1);
    }

    @Test
    void generatesDraftReferenceForUnconfirmedIssue() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-DRAFT", uid);
        long issueId = insertIssue(projectId, uid, "PENDING_REVIEW", "PENDING_EVIDENCE", null);

        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        assertThat(assessor.response().getStatus()).isEqualTo(201);
        assertThat((String) assessor.json("$.mode")).isEqualTo("DRAFT_REFERENCE");
        assertThat((Boolean) assessor.json("$.draftReference")).isTrue();
        assertThat((Object) assessor.json("$.issue.points")).isNull();
    }

    @Test
    void rejectsExplicitLiveOnUnconfirmedIssue() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-BADLIVE", uid);
        long issueId = insertIssue(projectId, uid, "PENDING_REVIEW", "PENDING_EVIDENCE", null);

        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId), "mode", "LIVE"));
        assertProblem(assessor, 400, "SAE-REM-1001");
        assertThat(assessor.body()).contains("只能生成草稿参考方案");
    }

    @Test
    void duplicateGenerationConflicts() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-DUP", uid);
        long issueId = insertIssue(projectId, uid, "CONFIRMED", "PENDING_EVIDENCE", new BigDecimal("2.00"));

        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        assertThat(assessor.response().getStatus()).isEqualTo(201);
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        assertProblem(assessor, 409, "SAE-REM-2002");
        assertThat(assessor.body()).contains("该问题已存在整改方案");
    }

    // ------------------------------------------------------------------ ② 详情 / 列表 / 编辑

    @Test
    void detailContainsVersionHistoryAndListForcesMine() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long adminId = userIdOf(ADMIN_USERNAME);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-LIST", uid);
        long assessorIssue = insertIssue(projectId, uid, "CONFIRMED", "PENDING_EVIDENCE", new BigDecimal("2.00"));
        long adminIssue = insertIssue(projectId, adminId, "CONFIRMED", "COMPLETE", new BigDecimal("1.00"));
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(assessorIssue)));
        admin.post("/api/remediations", Map.of("issueId", String.valueOf(adminIssue)));
        String remediationId = remediationIdOf(assessorIssue);

        // 详情：本人可读，含版本历史
        assessor.get("/api/remediations/" + remediationId);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.versions.length()")).isEqualTo(1);
        assertThat((String) assessor.json("$.versions[0].createdBy")).isEqualTo(String.valueOf(uid));

        // 列表：非 ADMIN 强制 mine —— assessor 只看到自己的 1 条
        assessor.get("/api/remediations");
        assertThat(((Number) assessor.json("$.total")).longValue()).isEqualTo(1L);
        // ADMIN 默认看全部 2 条；mine=true 只看自己
        admin.get("/api/remediations");
        assertThat(((Number) admin.json("$.total")).longValue()).isEqualTo(2L);
        admin.get("/api/remediations?mine=true");
        assertThat(((Number) admin.json("$.total")).longValue()).isEqualTo(1L);
        // projectId 过滤
        admin.get("/api/remediations?projectId=" + projectId);
        assertThat(((Number) admin.json("$.total")).longValue()).isEqualTo(2L);
    }

    @Test
    void patchCreatesVersion2WithHistoryAndLockConflict() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-PATCH", uid);
        long issueId = insertIssue(projectId, uid, "CONFIRMED", "PENDING_EVIDENCE", new BigDecimal("2.00"));
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        String remediationId = remediationIdOf(issueId);

        java.util.List<Map<String, Object>> newCorrective = java.util.List.of(Map.of(
                "action", "对风机机舱的灭火器立即泄压并复检",
                "object", "灭火器",
                "degree", "立即",
                "owner", "运维部门",
                "deadline", "24 小时内",
                "verification", "复查压力表读数并留存照片",
                "sourceLabel", "BASED_ON_FACT"));
        Map<String, Object> body = Map.of(
                "corrective", newCorrective,
                "preventive", java.util.List.of(Map.of(
                        "action", "按 SYN-REM-04-001 要求建立周期检查机制", "object", "灭火器台账",
                        "degree", "月度", "owner", "安全管理部门", "deadline", "长期",
                        "verification", "月度抽查记录", "sourceLabel", "AI_SUGGESTION")),
                "changeNote", "按现场复核结果更新责任部门");
        assessor.patch("/api/remediations/" + remediationId, body, 1);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.currentVersion")).isEqualTo(2);
        assertThat((Integer) assessor.json("$.version")).isEqualTo(2);
        assertThat((Integer) assessor.json("$.versions.length()")).isEqualTo(2);
        assertThat((String) assessor.json("$.versions[1].changeNote")).contains("现场复核");
        assertThat((Integer) assessor.json("$.corrective.length()")).isEqualTo(1);
        assertThat((String) assessor.json("$.corrective[0].owner")).isEqualTo("运维部门");
        assertThat((String) assessor.json("$.preventive[0].sourceLabel")).isEqualTo("AI_SUGGESTION");

        // 审计 REMEDIATION_UPDATED
        Long audits = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM audit_event
                WHERE event_type = 'REMEDIATION_UPDATED' AND target_id = ?
                """, Long.class, remediationId);
        assertThat(audits).isEqualTo(1);

        // If-Match 缺失 → 400 SAE-SYS-1001；版本过期 → 409 SAE-REM-2004
        assessor.patch("/api/remediations/" + remediationId, body, null);
        assertProblem(assessor, 400, "SAE-SYS-1001");
        assessor.patch("/api/remediations/" + remediationId, body, 1);
        assertProblem(assessor, 409, "SAE-REM-2004");
        assertThat(((Number) assessor.json("$.currentVersion")).intValue()).isEqualTo(2);
    }

    @Test
    void patchValidatesMeasures() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-VALID", uid);
        long issueId = insertIssue(projectId, uid, "CONFIRMED", "PENDING_EVIDENCE", new BigDecimal("2.00"));
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        String remediationId = remediationIdOf(issueId);

        // 空动作 → 400 SAE-REM-1001 + fieldErrors
        assessor.patch("/api/remediations/" + remediationId,
                Map.of("corrective", java.util.List.of(Map.of("object", "灭火器"))), 1);
        assertProblem(assessor, 400, "SAE-REM-1001");
        assertThat(assessor.body()).contains("措施动作不能为空");
    }

    // ------------------------------------------------------------------ ③ 导出 docx

    @Test
    void exportProducesPoiReadableDocxWithFlags() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-EXPORT", uid);
        long issueId = insertIssue(projectId, uid, "PENDING_REVIEW", "PENDING_EVIDENCE", null);
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        String remediationId = remediationIdOf(issueId);

        assessor.post("/api/remediations/" + remediationId + "/export", Map.of());
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat(assessor.response().getContentType())
                .contains("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        String disposition = assessor.response().getHeader("Content-Disposition");
        assertThat(disposition).contains("filename*=UTF-8''");
        assertThat(java.net.URLDecoder.decode(disposition, StandardCharsets.UTF_8))
                .contains("整改方案-" + issueId + "-v1.docx");

        // docx 可被 POI 重新打开，且含标题与三个标识（草稿参考 + 证据待补 + 演示数据）
        byte[] bytes = assessor.response().getContentAsByteArray();
        assertThat(bytes[0]).isEqualTo((byte) 'P');
        assertThat(bytes[1]).isEqualTo((byte) 'K'); // zip 容器
        String text = docxText(bytes);
        assertThat(text).contains("整改方案（演示）");
        assertThat(text).contains("一、问题摘要");
        assertThat(text).contains("压力表超压");
        assertThat(text).contains("SYN-REM-04-001");
        assertThat(text).contains("严重");
        assertThat(text).contains("证据待补");
        assertThat(text).contains("标识：草稿参考，未入台账；证据待补；演示数据");
        // 导出落痕
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT exported_at, exported_version FROM remediation WHERE id = ?", Long.parseLong(remediationId));
        assertThat(row.get("exported_at")).isNotNull();
        assertThat(((Number) row.get("exported_version")).intValue()).isEqualTo(1);
        Long audits = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM audit_event
                WHERE event_type = 'REMEDIATION_EXPORTED' AND target_id = ?
                """, Long.class, remediationId);
        assertThat(audits).isEqualTo(1);

        // 导出后编辑 → 仍走 PATCH 新版本（v2），不抛 409
        assessor.patch("/api/remediations/" + remediationId,
                Map.of("changeNote", "导出后补充措施"), 1);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.currentVersion")).isEqualTo(2);
    }

    @Test
    void exportVoidedIssueConflicts() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-VOID", uid);
        long issueId = insertIssue(projectId, uid, "CONFIRMED", "PENDING_EVIDENCE", new BigDecimal("2.00"));
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        String remediationId = remediationIdOf(issueId);

        // 问题单作废（直接改状态模拟 F3 作废终态）
        jdbcTemplate.update("UPDATE issue SET state = 'VOIDED', void_reason = '误报' WHERE id = ?", issueId);
        assessor.post("/api/remediations/" + remediationId + "/export", Map.of());
        assertProblem(assessor, 409, "SAE-REM-2003");
        assertThat(assessor.body()).contains("该问题已作废，方案不参与导出");
    }

    // ------------------------------------------------------------------ ④ 越权 / 不存在 / 未登录

    @Test
    void ownershipAndNotFound() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = userIdOf(ASSESSOR_USERNAME);
        long projectId = insertProject("SYN-REM-AUTH", uid);
        long issueId = insertIssue(projectId, uid, "CONFIRMED", "PENDING_EVIDENCE", new BigDecimal("2.00"));
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        String remediationId = remediationIdOf(issueId);

        // 其他非 ADMIN 用户 → 404（插入同事账号）
        long colleagueId = insertUser("colleague-rem", encodePassword(STRONG_NEW_PASSWORD), "同事", "ASSESSOR", false);
        TestApi colleague = newApi();
        colleague.login("colleague-rem", STRONG_NEW_PASSWORD);
        colleague.get("/api/remediations/" + remediationId);
        assertProblem(colleague, 404, "SAE-REM-2001");
        colleague.post("/api/remediations/" + remediationId + "/export", Map.of());
        assertProblem(colleague, 404, "SAE-REM-2001");

        // ADMIN 可访问他人方案
        admin.get("/api/remediations/" + remediationId);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        // 在他人问题单上生成 → 404
        long adminIssue = insertIssue(projectId, userIdOf(ADMIN_USERNAME), "CONFIRMED", "COMPLETE",
                new BigDecimal("1.00"));
        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(adminIssue)));
        assertProblem(assessor, 404, "SAE-REM-2001");

        // 不存在 → 404
        assessor.get("/api/remediations/999999");
        assertProblem(assessor, 404, "SAE-REM-2001");
    }

    @Test
    void requiresLogin() throws Exception {
        TestApi anonymous = newApi();
        anonymous.post("/api/remediations", Map.of("issueId", "1"));
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
        anonymous.get("/api/remediations");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }
}
