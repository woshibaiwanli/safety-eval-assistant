package com.sae.remediation.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * remediation / remediation_version 表的数据访问（JdbcClient + 手写参数化 SQL），
 * 不做业务判定。JSONB 列以文本读写（CAST(:x AS jsonb) / getString）。
 */
@Repository
public class RemediationRepository {

    private static final String COLUMNS =
            "id, issue_id, project_id, mode, issue_snapshot, clause_id, clause_no, rule_code, severity,"
                    + " corrective, preventive, extra_measures, current_version, exported_at, exported_version,"
                    + " ai_call_id, prompt_version, model_id, version, created_by, created_at, updated_at";
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private final JdbcClient jdbc;
    private final RowMapper<RemediationRow> rowMapper;

    public RemediationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.rowMapper = this::mapRow;
    }

    /** remediation 行（JSON 列为原始 JSON 文本；时间已转 +08:00）。 */
    public record RemediationRow(
            long id,
            long issueId,
            long projectId,
            String mode,
            String issueSnapshot,
            Long clauseId,
            String clauseNo,
            String ruleCode,
            String severity,
            String corrective,
            String preventive,
            String extraMeasures,
            int currentVersion,
            OffsetDateTime exportedAt,
            Integer exportedVersion,
            String aiCallId,
            String promptVersion,
            String modelId,
            int version,
            long createdBy,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
    }

    /** remediation_version 行。 */
    public record VersionRow(int version, String changeNote, OffsetDateTime createdAt, long createdBy) {
    }

    /** 插入整改方案主行，返回自增 id（调用方须在事务内执行）。 */
    public long insert(long issueId, long projectId, String mode, String issueSnapshotJson, Long clauseId,
                       String clauseNo, String ruleCode, String severity,
                       String correctiveJson, String preventiveJson, String extraMeasuresJson,
                       String aiCallId, String promptVersion, String modelId, long createdBy) {
        Long id = jdbc.sql("""
                        INSERT INTO remediation
                            (issue_id, project_id, mode, issue_snapshot, clause_id, clause_no, rule_code, severity,
                             corrective, preventive, extra_measures, current_version,
                             ai_call_id, prompt_version, model_id, version, created_by)
                        VALUES
                            (:issueId, :projectId, :mode, CAST(:issueSnapshot AS jsonb), :clauseId, :clauseNo,
                             :ruleCode, :severity,
                             CAST(:corrective AS jsonb), CAST(:preventive AS jsonb), CAST(:extraMeasures AS jsonb),
                             1,
                             CAST(:aiCallId AS uuid), :promptVersion, :modelId, 1, :createdBy)
                        RETURNING id
                        """)
                .param("issueId", issueId, Types.BIGINT)
                .param("projectId", projectId, Types.BIGINT)
                .param("mode", mode)
                .param("issueSnapshot", issueSnapshotJson)
                .param("clauseId", clauseId, Types.BIGINT)
                .param("clauseNo", nullIfBlank(clauseNo), Types.VARCHAR)
                .param("ruleCode", nullIfBlank(ruleCode), Types.VARCHAR)
                .param("severity", nullIfBlank(severity), Types.VARCHAR)
                .param("corrective", correctiveJson)
                .param("preventive", preventiveJson)
                .param("extraMeasures", extraMeasuresJson)
                .param("aiCallId", nullIfBlank(aiCallId), Types.VARCHAR)
                .param("promptVersion", nullIfBlank(promptVersion), Types.VARCHAR)
                .param("modelId", nullIfBlank(modelId), Types.VARCHAR)
                .param("createdBy", createdBy, Types.BIGINT)
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    /** 插入一个版本快照（v1 生成时与 PATCH 新版本都走这里）。 */
    public void insertVersion(long remediationId, int version, String changeNote, long createdBy) {
        jdbc.sql("""
                        INSERT INTO remediation_version (remediation_id, version, corrective, preventive, extra_measures,
                                                         change_note, created_by)
                        SELECT :remediationId, :version, r.corrective, r.preventive, r.extra_measures,
                               :changeNote, :createdBy
                        FROM remediation r WHERE r.id = :remediationId
                        """)
                .param("remediationId", remediationId, Types.BIGINT)
                .param("version", version, Types.INTEGER)
                .param("changeNote", nullIfBlank(changeNote), Types.VARCHAR)
                .param("createdBy", createdBy, Types.BIGINT)
                .update();
    }

    /** PATCH 措施整体替换 + 版本推进（current_version 与乐观锁 version 同步 +1）。 */
    public int updateMeasures(long id, String correctiveJson, String preventiveJson, String extraMeasuresJson,
                              int newVersion) {
        return jdbc.sql("""
                        UPDATE remediation
                        SET corrective = CAST(:corrective AS jsonb),
                            preventive = CAST(:preventive AS jsonb),
                            extra_measures = CAST(:extraMeasures AS jsonb),
                            current_version = :newVersion,
                            version = :newVersion,
                            updated_at = now()
                        WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("corrective", correctiveJson)
                .param("preventive", preventiveJson)
                .param("extraMeasures", extraMeasuresJson)
                .param("newVersion", newVersion, Types.INTEGER)
                .param("id", id, Types.BIGINT)
                .update();
    }

    /** 导出落痕：exported_at / exported_version。 */
    public int markExported(long id, int exportedVersion) {
        return jdbc.sql("""
                        UPDATE remediation
                        SET exported_at = now(), exported_version = :exportedVersion, updated_at = now()
                        WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("exportedVersion", exportedVersion, Types.INTEGER)
                .param("id", id, Types.BIGINT)
                .update();
    }

    /** 按 id 取未删除方案；不存在返回空。 */
    public Optional<RemediationRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM remediation WHERE id = :id AND deleted_at IS NULL")
                .param("id", id, Types.BIGINT)
                .query(rowMapper)
                .optional();
    }

    /** 同一问题是否已有未删除方案（POST 生成前查重）。 */
    public boolean existsActiveByIssue(long issueId) {
        Long count = jdbc.sql("SELECT count(*) FROM remediation WHERE issue_id = :issueId AND deleted_at IS NULL")
                .param("issueId", issueId, Types.BIGINT)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    /** 版本历史（version 升序）。 */
    public List<VersionRow> versions(long remediationId) {
        return jdbc.sql("""
                        SELECT version, change_note, created_at, created_by
                        FROM remediation_version WHERE remediation_id = :id
                        ORDER BY version ASC
                        """)
                .param("id", remediationId, Types.BIGINT)
                .query((rs, rowNum) -> new VersionRow(rs.getInt("version"), rs.getString("change_note"),
                        at8(rs.getObject("created_at", OffsetDateTime.class)), rs.getLong("created_by")))
                .list();
    }

    /** 分页查询（projectId / createdBy 可选过滤）；按 updated_at DESC, id DESC。 */
    public List<RemediationRow> search(Long projectIdOrNull, Long createdByOrNull, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(projectIdOrNull, createdByOrNull, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM remediation" + where
                        + " ORDER BY updated_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(rowMapper)
                .list();
    }

    public long count(Long projectIdOrNull, Long createdByOrNull) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(projectIdOrNull, createdByOrNull, params);
        Long total = jdbc.sql("SELECT count(*) FROM remediation" + where)
                .params(params)
                .query(Long.class)
                .single();
        return total == null ? 0L : total;
    }

    /**
     * 条款所属标准是否为演示/自定义未核验库（导出 docx 的“演示数据”标识来源）。
     *
     * <p>为什么在 remediation.infra 直接做只读 SQL：IssueReadPort 契约（issue.api）不携带
     * is_custom_unverified，而架构规则不允许 remediation 依赖 kb.api 的 Java 类型；
     * 这里仅按 clause_id 只读联查 kb_clause/standard_document 两列，不引入任何 Java 依赖。</p>
     */
    public boolean isClauseCustomUnverified(Long clauseId) {
        if (clauseId == null) {
            return false;
        }
        try {
            Boolean flag = jdbc.sql("""
                            SELECT d.is_custom_unverified
                            FROM kb_clause k
                            JOIN standard_document d ON d.id = k.document_id
                            WHERE k.id = :clauseId AND k.deleted_at IS NULL
                            """)
                    .param("clauseId", clauseId, Types.BIGINT)
                    .query(Boolean.class)
                    .single();
            return Boolean.TRUE.equals(flag);
        } catch (RuntimeException ex) {
            // 查询失败不阻断导出（宁缺勿编：不标注演示数据）
            return false;
        }
    }

    private static String buildWhere(Long projectIdOrNull, Long createdByOrNull, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        if (projectIdOrNull != null) {
            where.append(" AND project_id = :projectId");
            params.put("projectId", projectIdOrNull);
        }
        if (createdByOrNull != null) {
            where.append(" AND created_by = :createdBy");
            params.put("createdBy", createdByOrNull);
        }
        return where.toString();
    }

    private RemediationRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long clauseId = rs.getLong("clause_id");
        Long clause = rs.wasNull() ? null : clauseId;
        int exportedVersion = rs.getInt("exported_version");
        Integer exportedVersionBoxed = rs.wasNull() ? null : exportedVersion;
        return new RemediationRow(
                rs.getLong("id"),
                rs.getLong("issue_id"),
                rs.getLong("project_id"),
                rs.getString("mode"),
                rs.getString("issue_snapshot"),
                clause,
                rs.getString("clause_no"),
                rs.getString("rule_code"),
                rs.getString("severity"),
                rs.getString("corrective"),
                rs.getString("preventive"),
                rs.getString("extra_measures"),
                rs.getInt("current_version"),
                at8(rs.getObject("exported_at", OffsetDateTime.class)),
                exportedVersionBoxed,
                rs.getString("ai_call_id"),
                rs.getString("prompt_version"),
                rs.getString("model_id"),
                rs.getInt("version"),
                rs.getLong("created_by"),
                at8(rs.getObject("created_at", OffsetDateTime.class)),
                at8(rs.getObject("updated_at", OffsetDateTime.class)));
    }

    private static OffsetDateTime at8(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(DISPLAY_OFFSET);
    }

    private static String nullIfBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
