package com.sae.ledger.support;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 台账测试数据播种器：issue 模块尚在并行开发，直接用 jdbcTemplate 插入
 * enterprise_profile / project / issue / issue_ledger 行（绕过确认流程）。
 * 集成测试每个用例前 TRUNCATE RESTART IDENTITY，identity 从 1 重新开始。
 */
public class LedgerSeeder {

    private final JdbcTemplate jdbc;

    public LedgerSeeder(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按用户名取 app_user.id。 */
    public long userId(String username) {
        Long id = jdbc.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class, username);
        if (id == null) {
            throw new AssertionError("用户不存在：" + username);
        }
        return id;
    }

    /** 插入项目（连带企业档案行），返回项目 id。 */
    public long insertProject(String name, String code, long createdBy) {
        Long profileId = jdbc.queryForObject("""
                INSERT INTO enterprise_profile (company_name, industry, created_by)
                VALUES (?, '陆上风电', ?) RETURNING id
                """, Long.class, name + "-档案", createdBy);
        Long projectId = jdbc.queryForObject("""
                INSERT INTO project (name, code, industry, enterprise_profile_id, created_by)
                VALUES (?, ?, '陆上风电', ?, ?) RETURNING id
                """, Long.class, name, code, profileId, createdBy);
        if (projectId == null) {
            throw new AssertionError("插入项目失败：" + code);
        }
        return projectId;
    }

    /**
     * 插入一对 issue + issue_ledger 行（确认口径由参数决定：CONFIRMED 或 VOIDED）。
     *
     * @param voidedAt       作废时间（null = 未作废）
     * @param voidReason     作废原因（null = 未作废）
     * @return 台账行 id
     */
    public long insertLedgerRow(long projectId, String issueState, OffsetDateTime confirmedAt,
                                String issueType, String severity, String clauseNo, String ruleCode,
                                String points, String pointsState, String evidenceStatus,
                                String normalizedText, OffsetDateTime voidedAt, String voidReason) {
        long adminId = userId("admin");
        Long issueId = jdbc.queryForObject("""
                INSERT INTO issue (project_id, state, evidence_status, input_text, normalized_text,
                                   points, points_state, rule_code, confirmed_by, confirmed_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, projectId, issueState, evidenceStatus,
                "测试输入：" + normalizedText, normalizedText, new java.math.BigDecimal(points), pointsState,
                ruleCode, adminId, timestamp(confirmedAt), adminId);
        Long ledgerId = jdbc.queryForObject("""
                INSERT INTO issue_ledger (issue_id, project_id, issue_state, points, points_state,
                                          issue_type, severity, clause_no, rule_code, normalized_text,
                                          voided_at, void_reason, evidence_status, confirmed_by, confirmed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
                """, Long.class, issueId, projectId, issueState, new java.math.BigDecimal(points),
                pointsState, issueType, severity, clauseNo, ruleCode, normalizedText,
                voidedAt == null ? null : timestamp(voidedAt), voidReason, evidenceStatus,
                adminId, timestamp(confirmedAt));
        if (ledgerId == null) {
            throw new AssertionError("插入台账行失败：issueId=" + issueId);
        }
        return ledgerId;
    }

    private static Timestamp timestamp(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
