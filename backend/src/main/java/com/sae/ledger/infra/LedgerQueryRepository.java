package com.sae.ledger.infra;

import com.sae.ledger.app.LedgerFilter;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * issue_ledger 表只读数据访问（JdbcClient 直查，不依赖 issue 模块）。
 *
 * <p>口径说明：作废条目 issue_state='VOIDED'，其余视为已确认（确认入账的行只有 CONFIRMED/VOIDED 两种状态）。</p>
 */
@Repository
public class LedgerQueryRepository {

    private static final String COLUMNS =
            "id, issue_id, project_id, issue_state, points, points_state, issue_type, severity,"
                    + " clause_id, clause_no, rule_id, rule_code, normalized_text, voided_at, void_reason,"
                    + " evidence_status, confirmed_by, confirmed_at";

    private final JdbcClient jdbc;
    private final RowMapper<LedgerRow> rowMapper;

    public LedgerQueryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.rowMapper = this::mapRow;
    }

    /** issue_ledger 行（confirmedAt/voidedAt 已转 +08:00）。 */
    public record LedgerRow(
            long id,
            long issueId,
            long projectId,
            String issueState,
            BigDecimal points,
            String pointsState,
            String issueType,
            String severity,
            Long clauseId,
            String clauseNo,
            Long ruleId,
            String ruleCode,
            String normalizedText,
            OffsetDateTime voidedAt,
            String voidReason,
            String evidenceStatus,
            long confirmedBy,
            OffsetDateTime confirmedAt) {
    }

    /** 统计汇总（作废口径：confirmedCount 不含作废；totalDeduction 不含作废；IncludingVoided 含作废）。 */
    public record StatsSummaryRow(
            long confirmedCount,
            long voidedCount,
            BigDecimal totalDeduction,
            BigDecimal totalDeductionIncludingVoided,
            long pendingManualCount,
            long pendingEvidenceCount) {
    }

    /** 分组统计行（byType/bySeverity/byClause 共用；作废行不参与分组）。 */
    public record GroupRow(String key, long count, BigDecimal points) {
    }

    /** 分页查询台账行；按 confirmed_at DESC, id DESC（与列表语义一致）。 */
    public List<LedgerRow> search(LedgerFilter filter, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(filter, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM issue_ledger" + where
                        + " ORDER BY confirmed_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(rowMapper)
                .list();
    }

    /** 满足筛选的行数（导出行数上限校验用）。 */
    public long count(LedgerFilter filter) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(filter, params);
        Long total = jdbc.sql("SELECT count(*) FROM issue_ledger" + where)
                .params(params)
                .query(Long.class)
                .single();
        return total == null ? 0L : total;
    }

    /** 五个计数字段一次查询取齐（作废条目始终参与统计，filter 用 forStats() 口径）。 */
    public StatsSummaryRow statsSummary(LedgerFilter filter) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(filter, params);
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE issue_state <> 'VOIDED') AS confirmed_count,
                               count(*) FILTER (WHERE issue_state = 'VOIDED') AS voided_count,
                               coalesce(sum(points) FILTER (WHERE issue_state <> 'VOIDED'), 0) AS total_deduction,
                               coalesce(sum(points), 0) AS total_including_voided,
                               count(*) FILTER (WHERE issue_state <> 'VOIDED' AND points_state = 'PENDING_MANUAL') AS pending_manual,
                               count(*) FILTER (WHERE issue_state <> 'VOIDED' AND evidence_status = 'PENDING_EVIDENCE') AS pending_evidence
                        FROM issue_ledger
                        """ + where)
                .params(params)
                .query((rs, rowNum) -> new StatsSummaryRow(
                        rs.getLong("confirmed_count"),
                        rs.getLong("voided_count"),
                        rs.getBigDecimal("total_deduction"),
                        rs.getBigDecimal("total_including_voided"),
                        rs.getLong("pending_manual"),
                        rs.getLong("pending_evidence")))
                .single();
    }

    /** 按问题类型分组（仅非作废行；按条数降序）。 */
    public List<GroupRow> groupByType(LedgerFilter filter) {
        return group(filter, "issue_type");
    }

    /** 按严重等级分组（仅非作废行；按条数降序）。 */
    public List<GroupRow> groupBySeverity(LedgerFilter filter) {
        return group(filter, "severity");
    }

    /** 按条款号分组 top10（仅非作废行；按条数降序，条数相同按条款号升序）。 */
    public List<GroupRow> groupByClauseTop10(LedgerFilter filter) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = appendNonVoided(buildWhere(filter, params));
        params.put("limit", 10);
        return jdbc.sql("""
                        SELECT coalesce(clause_no, '—') AS grp, count(*) AS cnt, coalesce(sum(points), 0) AS pts
                        FROM issue_ledger
                        """ + where + " GROUP BY grp ORDER BY cnt DESC, grp ASC LIMIT :limit")
                .params(params)
                .query((rs, rowNum) -> new GroupRow(rs.getString("grp"), rs.getLong("cnt"), rs.getBigDecimal("pts")))
                .list();
    }

    /** 通用分组（列名来自本类常量调用点，无注入风险）。 */
    private List<GroupRow> group(LedgerFilter filter, String column) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = appendNonVoided(buildWhere(filter, params));
        return jdbc.sql("SELECT coalesce(" + column + ", '—') AS grp, count(*) AS cnt,"
                        + " coalesce(sum(points), 0) AS pts FROM issue_ledger" + where
                        + " GROUP BY grp ORDER BY cnt DESC, grp ASC")
                .params(params)
                .query((rs, rowNum) -> new GroupRow(rs.getString("grp"), rs.getLong("cnt"), rs.getBigDecimal("pts")))
                .list();
    }

    /** 分组只统计非作废行：把「非作废」条件并入 WHERE（无筛选条件时补 WHERE 关键字）。 */
    private static String appendNonVoided(String where) {
        return where.isEmpty() ? " WHERE issue_state <> 'VOIDED'" : where + " AND issue_state <> 'VOIDED'";
    }

    /**
     * 组装 WHERE 子句。统计场景传入的 filter 已含 includeVoided=true，因此作废过滤条件自然不生效；
     * 列表/导出场景 includeVoided=false 时排除作废行。
     */
    private static String buildWhere(LedgerFilter filter, Map<String, Object> params) {
        List<String> conditions = new ArrayList<>();
        if (filter.projectId() != null) {
            conditions.add("project_id = :projectId");
            params.put("projectId", filter.projectId());
        }
        if (filter.fromStart() != null) {
            conditions.add("confirmed_at >= :fromStart");
            params.put("fromStart", Timestamp.from(filter.fromStart().toInstant()));
        }
        if (filter.toEndExclusive() != null) {
            conditions.add("confirmed_at < :toEnd");
            params.put("toEnd", Timestamp.from(filter.toEndExclusive().toInstant()));
        }
        if (filter.type() != null) {
            conditions.add("issue_type = :issueType");
            params.put("issueType", filter.type());
        }
        if (filter.severity() != null) {
            conditions.add("severity = :severity");
            params.put("severity", filter.severity());
        }
        if (filter.qLikePattern() != null) {
            conditions.add("normalized_text ILIKE ('%' || :qPattern || '%')");
            params.put("qPattern", filter.qLikePattern());
        }
        if (!filter.includeVoided()) {
            conditions.add("issue_state <> 'VOIDED'");
        }
        StringBuilder where = new StringBuilder();
        for (int i = 0; i < conditions.size(); i++) {
            where.append(i == 0 ? " WHERE " : " AND ").append(conditions.get(i));
        }
        return where.toString();
    }

    private LedgerRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long clauseId = rs.getLong("clause_id");
        Long clause = rs.wasNull() ? null : clauseId;
        long ruleId = rs.getLong("rule_id");
        Long rule = rs.wasNull() ? null : ruleId;
        BigDecimal points = rs.getBigDecimal("points");
        OffsetDateTime voidedAt = toDisplay(rs.getObject("voided_at", OffsetDateTime.class));
        return new LedgerRow(
                rs.getLong("id"),
                rs.getLong("issue_id"),
                rs.getLong("project_id"),
                rs.getString("issue_state"),
                points,
                rs.getString("points_state"),
                rs.getString("issue_type"),
                rs.getString("severity"),
                clause,
                rs.getString("clause_no"),
                rule,
                rs.getString("rule_code"),
                rs.getString("normalized_text"),
                voidedAt,
                rs.getString("void_reason"),
                rs.getString("evidence_status"),
                rs.getLong("confirmed_by"),
                toDisplay(rs.getObject("confirmed_at", OffsetDateTime.class)));
    }

    private static OffsetDateTime toDisplay(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(LedgerFilter.DISPLAY_OFFSET);
    }
}
