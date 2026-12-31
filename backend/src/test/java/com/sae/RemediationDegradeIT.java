package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.support.FakeIssuePortConfig;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * F4-1 AI 生成失败降级集成测试（m5-spec §B4）：REAL 模式但未配置 Key/BaseUrl →
 * POST /api/remediations → 503 SAE-AI-4005（detail 为中文降级文案），
 * remediation 不落库、无 REMEDIATION_GENERATED 审计。
 *
 * <p>issue 模块并行开发中：同 RemediationIT，用 FakeIssuePortConfig 提供 fake IssueReadPort
 * （仅本类上下文生效）+ jdbcTemplate 直插最小数据。</p>
 */
@Import(FakeIssuePortConfig.class)
class RemediationDegradeIT extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** REAL 模式 + 空 Key/BaseUrl + 非空模型名 → AI_NOT_CONFIGURED（同 InterpretDegradeIT 口径）。 */
    @DynamicPropertySource
    static void realModeWithoutCredentials(DynamicPropertyRegistry registry) {
        registry.add("sae.ai.mode", () -> "REAL");
        registry.add("sae.ai.api-key", () -> "");
        registry.add("sae.ai.base-url", () -> "");
        registry.add("sae.ai.chat-model", () -> "stub-chat-v0");
        registry.add("sae.ai.embedding-model", () -> "stub-embed-v1");
    }

    @Test
    void generateWithoutRealModelFailsWith503AiNotConfigured() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        long uid = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class,
                ASSESSOR_USERNAME);
        Long profileId = jdbcTemplate.queryForObject(
                "INSERT INTO enterprise_profile (company_name) VALUES ('演示风电企业') RETURNING id", Long.class);
        Long projectId = jdbcTemplate.queryForObject("""
                INSERT INTO project (name, code, industry, enterprise_profile_id, created_by)
                VALUES ('演示降级项目', 'SYN-REM-DEGRADE', '风电', ?, ?) RETURNING id
                """, Long.class, profileId, uid);
        Long clauseId = jdbcTemplate.queryForObject("""
                INSERT INTO standard_document (name, standard_no, source_type, lifecycle_state, effect_status)
                VALUES ('合成风电安全标准', 'SYN-REM-DEG-2026', 'CUSTOM', 'PUBLISHED', 'EFFECTIVE') RETURNING id
                """, Long.class);
        Long versionId = jdbcTemplate.queryForObject("""
                INSERT INTO standard_version (document_id, version_label, version_no, effect_status, is_current)
                VALUES (?, 'V1.0', 1, 'EFFECTIVE', true) RETURNING id
                """, Long.class, clauseId);
        Long kbClauseId = jdbcTemplate.queryForObject("""
                INSERT INTO kb_clause (standard_version_id, document_id, clause_no, title, text_content, text_hash)
                VALUES (?, ?, 'SYN-REM-04-001', '风机机舱灭火器配置与检查', '机舱灭火器每月检查。', 'deadbeef')
                RETURNING id
                """, Long.class, versionId, clauseId);
        Long issueId = jdbcTemplate.queryForObject("""
                INSERT INTO issue (project_id, state, evidence_status, input_text, slots, followups,
                                   normalized_text, clause_id, rule_code, rule_snapshot, created_by)
                VALUES (?, 'CONFIRMED', 'PENDING_EVIDENCE', '风机机舱灭火器压力表超压。',
                        '{"defect":{"value":"压力表超压"}}'::jsonb, '[]'::jsonb, '风机机舱灭火器压力表超压。', ?, 'R-FIRE-001',
                        '{"ruleLevel":"SEVERE","ruleSummary":"固定分 1 分/项"}'::jsonb, ?)
                RETURNING id
                """, Long.class, projectId, kbClauseId, uid);

        assessor.post("/api/remediations", Map.of("issueId", String.valueOf(issueId)));
        // 降级透传：503 + SAE-AI-4005，detail 为中文文案
        assertProblem(assessor, 503, "SAE-AI-4005");
        assertThat(assessor.body()).contains("未配置真实模型");

        // 失败不落库：无 remediation 行、无生成审计
        Long remediations = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM remediation WHERE issue_id = ?", Long.class, issueId);
        assertThat(remediations).isZero();
        Long audits = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM audit_event WHERE event_type = 'REMEDIATION_GENERATED' AND target_id = ?
                """, Long.class, String.valueOf(issueId));
        assertThat(audits).isZero();
    }
}
