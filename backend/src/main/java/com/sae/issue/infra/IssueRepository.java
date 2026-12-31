package com.sae.issue.infra;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * issue / issue_ledger 表的数据访问（JdbcClient + 手写参数化 SQL；V12/V13 迁移）。
 *
 * <p>所有查询带 {@code deleted_at IS NULL}；写操作（编辑/核定/提交/确认/驳回/作废）都走
 * {@code WHERE id=:id AND version=:expectedVersion} 乐观锁并 {@code version = version + 1}，
 * 返回空行表示版本冲突或状态已变化（应用层翻译为 409 SAE-ISSUE-2003）。JSONB 一律 {@code CAST(? AS jsonb)} 写入、
 * {@code ::text} 读出（由应用层用 ObjectMapper 解析）。</p>
 */
@Repository
public class IssueRepository {

    private static final String COLUMNS = """
            id, project_id, profile_id, profile_version, state, evidence_status, input_text,
            slots::text AS slots, followups::text AS followups, normalized_text,
            clause_id, standard_version_id, rule_id, rule_code, rule_snapshot::text AS rule_snapshot,
            quantity, unit, points, points_state, manual_points, manual_reason, missing_count,
            evidence::text AS evidence, pending_evidence::text AS pending_evidence,
            source_issue_id, reject_reason, void_reason, confirmed_by, confirmed_at,
            version, created_by, created_at, updated_at
            """;

    /**
     * 问题单行（JSONB 字段保持原始 JSON 文本，由应用层解析；时间原样带偏移，DTO 层统一 +08:00）。
     */
    public record IssueRow(
            long id, long projectId, Long profileId, Integer profileVersion, String state, String evidenceStatus,
            String inputText, String slotsJson, String followupsJson, String normalizedText,
            Long clauseId, Long standardVersionId, Long ruleId, String ruleCode, String ruleSnapshotJson,
            BigDecimal quantity, String unit, BigDecimal points, String pointsState,
            BigDecimal manualPoints, String manualReason, int missingCount,
            String evidenceJson, String pendingEvidenceJson,
            Long sourceIssueId, String rejectReason, String voidReason,
            Long confirmedBy, OffsetDateTime confirmedAt,
            int version, long createdBy, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    private final JdbcClient jdbc;
    private final RowMapper<IssueRow> rowMapper;

    public IssueRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.rowMapper = this::mapRow;
    }

    private IssueRow mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new IssueRow(
                rs.getLong("id"),
                rs.getLong("project_id"),
                nullableLong(rs, "profile_id"),
                (Integer) nullableObject(rs, "profile_version"),
                rs.getString("state"),
                rs.getString("evidence_status"),
                rs.getString("input_text"),
                rs.getString("slots"),
                rs.getString("followups"),
                rs.getString("normalized_text"),
                nullableLong(rs, "clause_id"),
                nullableLong(rs, "standard_version_id"),
                nullableLong(rs, "rule_id"),
                rs.getString("rule_code"),
                rs.getString("rule_snapshot"),
                rs.getBigDecimal("quantity"),
                rs.getString("unit"),
                rs.getBigDecimal("points"),
                rs.getString("points_state"),
                rs.getBigDecimal("manual_points"),
                rs.getString("manual_reason"),
                rs.getInt("missing_count"),
                rs.getString("evidence"),
                rs.getString("pending_evidence"),
                nullableLong(rs, "source_issue_id"),
                rs.getString("reject_reason"),
                rs.getString("void_reason"),
                nullableLong(rs, "confirmed_by"),
                rs.getObject("confirmed_at", OffsetDateTime.class),
                rs.getInt("version"),
                rs.getLong("created_by"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Object nullableObject(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        Object value = rs.getObject(column);
        return rs.wasNull() ? null : value;
    }

    // ------------------------------------------------------------------ 写入

    /** 新建问题单（state=DRAFT、slots/followups/evidence 为空、points_state=PENDING_SUPPLEMENT）。 */
    public IssueRow insert(long projectId, Long profileId, Integer profileVersion, String inputText, long createdBy) {
        return jdbc.sql("""
                        INSERT INTO issue (project_id, profile_id, profile_version, state, evidence_status,
                            input_text, slots, followups, points_state, evidence, pending_evidence,
                            missing_count, version, created_by)
                        VALUES (:projectId, :profileId, :profileVersion, 'DRAFT', 'PENDING_EVIDENCE',
                            :inputText, '{}'::jsonb, '[]'::jsonb, 'PENDING_SUPPLEMENT', '[]'::jsonb, '[]'::jsonb,
                            0, 1, :createdBy)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("projectId", projectId)
                .param("profileId", profileId, Types.BIGINT)
                .param("profileVersion", profileVersion, Types.INTEGER)
                .param("inputText", inputText)
                .param("createdBy", createdBy, Types.BIGINT)
                .query(rowMapper)
                .single();
    }

    /** 复制新建（copy 用）：条款/规则引用沿用源单，数量/扣分清空。 */
    public IssueRow insertCopy(IssueRow source, String slotsJson, String followupsJson,
                               String normalizedText, int missingCount, long createdBy) {
        return jdbc.sql("""
                        INSERT INTO issue (project_id, profile_id, profile_version, state, evidence_status,
                            input_text, slots, followups, normalized_text, clause_id, standard_version_id,
                            rule_id, rule_code, rule_snapshot, points_state,
                            missing_count, evidence, pending_evidence, source_issue_id,
                            version, created_by)
                        VALUES (:projectId, :profileId, :profileVersion, 'DRAFT', 'PENDING_EVIDENCE',
                            :inputText, CAST(:slots AS jsonb), CAST(:followups AS jsonb), :normalizedText,
                            :clauseId, :standardVersionId, :ruleId, :ruleCode, CAST(:ruleSnapshot AS jsonb),
                            'PENDING_SUPPLEMENT', :missingCount, '[]'::jsonb, '[]'::jsonb,
                            :sourceIssueId, 1, :createdBy)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("projectId", source.projectId())
                .param("profileId", source.profileId(), Types.BIGINT)
                .param("profileVersion", source.profileVersion(), Types.INTEGER)
                .param("inputText", source.inputText())
                .param("slots", slotsJson, Types.VARCHAR)
                .param("followups", followupsJson, Types.VARCHAR)
                .param("normalizedText", normalizedText)
                .param("clauseId", source.clauseId(), Types.BIGINT)
                .param("standardVersionId", source.standardVersionId(), Types.BIGINT)
                .param("ruleId", source.ruleId(), Types.BIGINT)
                .param("ruleCode", source.ruleCode())
                .param("ruleSnapshot", source.ruleSnapshotJson(), Types.VARCHAR)
                .param("missingCount", missingCount)
                .param("sourceIssueId", source.id(), Types.BIGINT)
                .param("createdBy", createdBy, Types.BIGINT)
                .query(rowMapper)
                .single();
    }

    // ------------------------------------------------------------------ 读取

    public Optional<IssueRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM issue WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    // ------------------------------------------------------------------ 乐观锁更新

    /**
     * 更新工作副本（抽取/追问/编辑后的整体落库）：清空人工核定字段（重算后人工调分失效），
     * version+1；返回空 = 版本冲突或记录不存在。
     */
    public Optional<IssueRow> updateWorkingCopy(long id, int expectedVersion, String state,
                                                String slotsJson, String followupsJson, String normalizedText,
                                                Long clauseId, Long standardVersionId,
                                                Long ruleId, String ruleCode, String ruleSnapshotJson,
                                                BigDecimal quantity, String unit,
                                                BigDecimal points, String pointsState, int missingCount) {
        return jdbc.sql("""
                        UPDATE issue
                           SET state = :state,
                               slots = CAST(:slots AS jsonb),
                               followups = CAST(:followups AS jsonb),
                               normalized_text = :normalizedText,
                               clause_id = :clauseId,
                               standard_version_id = :standardVersionId,
                               rule_id = :ruleId,
                               rule_code = :ruleCode,
                               rule_snapshot = CAST(:ruleSnapshot AS jsonb),
                               quantity = :quantity,
                               unit = :unit,
                               points = :points,
                               points_state = :pointsState,
                               manual_points = NULL,
                               manual_reason = NULL,
                               missing_count = :missingCount,
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .param("state", state)
                .param("slots", slotsJson, Types.VARCHAR)
                .param("followups", followupsJson, Types.VARCHAR)
                .param("normalizedText", normalizedText)
                .param("clauseId", clauseId, Types.BIGINT)
                .param("standardVersionId", standardVersionId, Types.BIGINT)
                .param("ruleId", ruleId, Types.BIGINT)
                .param("ruleCode", ruleCode)
                .param("ruleSnapshot", ruleSnapshotJson, Types.VARCHAR)
                .param("quantity", quantity, Types.NUMERIC)
                .param("unit", unit)
                .param("points", points, Types.NUMERIC)
                .param("pointsState", pointsState)
                .param("missingCount", missingCount)
                .query(rowMapper)
                .optional();
    }

    /** 后补证据：追加 evidence、更新证据状态与待补清单，version+1。 */
    public Optional<IssueRow> updateEvidence(long id, int expectedVersion, String evidenceJson,
                                             String evidenceStatus, String pendingEvidenceJson) {
        return jdbc.sql("""
                        UPDATE issue
                           SET evidence = CAST(:evidence AS jsonb),
                               evidence_status = :evidenceStatus,
                               pending_evidence = CAST(:pendingEvidence AS jsonb),
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .param("evidence", evidenceJson, Types.VARCHAR)
                .param("evidenceStatus", evidenceStatus)
                .param("pendingEvidence", pendingEvidenceJson, Types.VARCHAR)
                .query(rowMapper)
                .optional();
    }

    /** 人工核定扣分（score/manual）：points/manual_points/manual_reason/points_state，version+1。 */
    public Optional<IssueRow> updateManualScore(long id, int expectedVersion, BigDecimal points,
                                                BigDecimal manualPoints, String manualReason, String pointsState) {
        return jdbc.sql("""
                        UPDATE issue
                           SET points = :points,
                               manual_points = :manualPoints,
                               manual_reason = :manualReason,
                               points_state = :pointsState,
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .param("points", points, Types.NUMERIC)
                .param("manualPoints", manualPoints, Types.NUMERIC)
                .param("manualReason", manualReason)
                .param("pointsState", pointsState)
                .query(rowMapper)
                .optional();
    }

    /** 状态推进通用更新（提交复核/驳回）：version+1；返回空 = 版本冲突。 */
    public Optional<IssueRow> updateState(long id, int expectedVersion, String state,
                                          String rejectReason, String voidReason) {
        return jdbc.sql("""
                        UPDATE issue
                           SET state = :state,
                               reject_reason = COALESCE(:rejectReason, reject_reason),
                               void_reason = COALESCE(:voidReason, void_reason),
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .param("state", state)
                .param("rejectReason", rejectReason)
                .param("voidReason", voidReason)
                .query(rowMapper)
                .optional();
    }

    /** 确认入台账：state=CONFIRMED、evidence_status/pending_evidence、confirmed_by/at，version+1。 */
    public Optional<IssueRow> markConfirmed(long id, int expectedVersion, String evidenceStatus,
                                            String pendingEvidenceJson, long confirmedBy) {
        return jdbc.sql("""
                        UPDATE issue
                           SET state = 'CONFIRMED',
                               evidence_status = :evidenceStatus,
                               pending_evidence = CAST(:pendingEvidence AS jsonb),
                               confirmed_by = :confirmedBy,
                               confirmed_at = now(),
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND state = 'PENDING_REVIEW'
                           AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .param("evidenceStatus", evidenceStatus)
                .param("pendingEvidence", pendingEvidenceJson, Types.VARCHAR)
                .param("confirmedBy", confirmedBy, Types.BIGINT)
                .query(rowMapper)
                .optional();
    }

    /** 作废（终态）：state=VOIDED + void_reason，version+1。 */
    public Optional<IssueRow> markVoided(long id, int expectedVersion, String voidReason) {
        return updateState(id, expectedVersion, "VOIDED", null, voidReason);
    }

    // ------------------------------------------------------------------ 台账（issue_ledger）

    /** 确认事务内插入台账行（幂等：issue_id 唯一 + ON CONFLICT DO NOTHING）；返回台账 id，已存在返回 null。 */
    public Long insertLedger(IssueRow issue, String issueType, String severity, String clauseNo, long confirmedBy) {
        return jdbc.sql("""
                        INSERT INTO issue_ledger (issue_id, project_id, issue_state, points, points_state,
                            issue_type, severity, clause_id, clause_no, rule_id, rule_code,
                            normalized_text, evidence_status, confirmed_by, confirmed_at)
                        VALUES (:issueId, :projectId, :issueState, :points, :pointsState,
                            :issueType, :severity, :clauseId, :clauseNo, :ruleId, :ruleCode,
                            :normalizedText, :evidenceStatus, :confirmedBy, COALESCE(:confirmedAt, now()))
                        ON CONFLICT (issue_id) DO NOTHING
                        RETURNING id
                        """)
                .param("issueId", issue.id())
                .param("projectId", issue.projectId())
                .param("issueState", issue.state())
                .param("points", issue.points(), Types.NUMERIC)
                .param("pointsState", issue.pointsState())
                .param("issueType", issueType)
                .param("severity", severity)
                .param("clauseId", issue.clauseId(), Types.BIGINT)
                .param("clauseNo", clauseNo)
                .param("ruleId", issue.ruleId(), Types.BIGINT)
                .param("ruleCode", issue.ruleCode())
                .param("normalizedText", issue.normalizedText())
                .param("evidenceStatus", issue.evidenceStatus())
                .param("confirmedBy", confirmedBy, Types.BIGINT)
                .param("confirmedAt", issue.confirmedAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    public Long findLedgerIdByIssueId(long issueId) {
        return jdbc.sql("SELECT id FROM issue_ledger WHERE issue_id = :issueId")
                .param("issueId", issueId)
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    /** 作废后同步台账行（issue_state/voided_at/void_reason）。 */
    public int updateLedgerVoided(long issueId, String voidReason) {
        return jdbc.sql("""
                        UPDATE issue_ledger
                           SET issue_state = 'VOIDED', voided_at = now(), void_reason = :voidReason
                         WHERE issue_id = :issueId
                        """)
                .param("issueId", issueId)
                .param("voidReason", voidReason)
                .update();
    }

    // ------------------------------------------------------------------ 列表查询

    public List<IssueRow> search(List<String> states, Long projectId, Long createdBy, String keyword,
                                 int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(states, projectId, createdBy, keyword, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM issue" + where
                        + " ORDER BY updated_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(rowMapper)
                .list();
    }

    public long count(List<String> states, Long projectId, Long createdBy, String keyword) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(states, projectId, createdBy, keyword, params);
        Long total = jdbc.sql("SELECT count(*) FROM issue" + where).params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    private static String buildWhere(List<String> states, Long projectId, Long createdBy, String keyword,
                                     Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        conditions.add("deleted_at IS NULL");
        if (states != null && !states.isEmpty()) {
            // state 列带 CHECK 约束，且状态集合来自白名单校验，此处可安全拼入 IN
            conditions.add("state IN (:" + "states" + ")");
            params.put("states", states);
        }
        if (projectId != null) {
            conditions.add("project_id = :projectId");
            params.put("projectId", projectId);
        }
        if (createdBy != null) {
            conditions.add("created_by = :createdBy");
            params.put("createdBy", createdBy);
        }
        if (keyword != null && !keyword.isBlank()) {
            conditions.add("(input_text ILIKE :keyword OR normalized_text ILIKE :keyword)");
            params.put("keyword", "%" + keyword.replace("\\", "\\\\")
                    .replace("%", "\\%").replace("_", "\\_") + "%");
        }
        return " WHERE " + String.join(" AND ", conditions);
    }
}
