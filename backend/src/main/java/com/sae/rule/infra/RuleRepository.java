package com.sae.rule.infra;

import com.sae.rule.domain.CalcMode;
import com.sae.rule.domain.Rule;
import com.sae.rule.domain.RuleInput;
import com.sae.rule.domain.RuleLevel;
import com.sae.rule.domain.RuleState;
import com.sae.rule.domain.ScoringUnit;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * scoring_rule 表的数据访问（JdbcClient + 手写参数化 SQL）。
 *
 * <p>约定：所有查询都带 {@code deleted_at IS NULL}；草稿更新/发布/删除/停用都用
 * {@code WHERE id=:id AND version=:expectedVersion AND state=...} 乐观锁，返回空表示版本不匹配或状态已变化。
 * step_tiers 以 {@code CAST(:stepTiers AS jsonb)} 写入、{@code step_tiers::text} 读出。</p>
 */
@Repository
public class RuleRepository {

    private static final String COLUMNS = "id, rule_code, rule_version, title, rule_text, level, issue_type,"
            + " standard_version_id, clause_id, scoring_unit, calc_mode, unit_points, range_min, range_max,"
            + " step_tiers::text AS step_tiers, max_points, stackable, state, is_current, effective_from,"
            + " effective_to, source_note, reviewed_by, reviewed_at, published_by, published_at,"
            + " snapshot::text AS snapshot, version, created_by, updated_by, created_at, updated_at";

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final RowMapper<Rule> rowMapper;

    public RuleRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.rowMapper = this::mapRow;
    }

    private Rule mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new Rule(
                rs.getLong("id"),
                rs.getString("rule_code"),
                rs.getInt("rule_version"),
                rs.getString("title"),
                rs.getString("rule_text"),
                RuleLevel.valueOf(rs.getString("level")),
                rs.getString("issue_type"),
                nullableLong(rs, "standard_version_id"),
                nullableLong(rs, "clause_id"),
                ScoringUnit.valueOf(rs.getString("scoring_unit")),
                CalcMode.valueOf(rs.getString("calc_mode")),
                rs.getBigDecimal("unit_points"),
                rs.getBigDecimal("range_min"),
                rs.getBigDecimal("range_max"),
                RuleJson.fromStepTiersJson(objectMapper, rs.getString("step_tiers")),
                rs.getBigDecimal("max_points"),
                rs.getBoolean("stackable"),
                RuleState.valueOf(rs.getString("state")),
                rs.getBoolean("is_current"),
                rs.getObject("effective_from", LocalDate.class),
                rs.getObject("effective_to", LocalDate.class),
                rs.getString("source_note"),
                nullableLong(rs, "reviewed_by"),
                rs.getObject("reviewed_at", OffsetDateTime.class),
                nullableLong(rs, "published_by"),
                rs.getObject("published_at", OffsetDateTime.class),
                rs.getString("snapshot"),
                rs.getInt("version"),
                nullableLong(rs, "created_by"),
                nullableLong(rs, "updated_by"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    public Optional<Rule> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM scoring_rule WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    /**
     * 规则引擎读取口径（m5-spec §A5）：{@code state='PUBLISHED' AND is_current AND deleted_at IS NULL}
     * 且生效日期范围内（effective_from/effective_to 为空视为不限）。
     */
    private static final String PUBLISHED_CURRENT = """
            state = 'PUBLISHED' AND is_current AND deleted_at IS NULL
              AND (effective_from IS NULL OR effective_from <= CURRENT_DATE)
              AND (effective_to IS NULL OR effective_to >= CURRENT_DATE)
            """;

    /** 按 id 读取一条当前可用的已发布现行规则（含生效日期校验）；不可用返回空。 */
    public Optional<Rule> findPublishedCurrentById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM scoring_rule WHERE id = :id AND " + PUBLISHED_CURRENT)
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    /** 按规则编码读取当前可用规则（同编码多行时取版本号最大者）。 */
    public Optional<Rule> findPublishedCurrentByCode(String ruleCode) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM scoring_rule"
                        + " WHERE rule_code = :ruleCode AND " + PUBLISHED_CURRENT
                        + " ORDER BY rule_version DESC LIMIT 1")
                .param("ruleCode", ruleCode)
                .query(rowMapper)
                .optional();
    }

    /** 按条款 id 读取当前可用的已发布现行规则（m5-spec：按条款取唯一规则；多条时调用方按"无唯一匹配"处理）。 */
    public List<Rule> findPublishedCurrentByClauseId(long clauseId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM scoring_rule"
                        + " WHERE clause_id = :clauseId AND " + PUBLISHED_CURRENT
                        + " ORDER BY rule_code, rule_version DESC")
                .param("clauseId", clauseId)
                .query(rowMapper)
                .list();
    }

    /** 该编码最新版本（按 rule_version 倒序，未删）。 */
    public Optional<Rule> findLatestByCode(String ruleCode) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM scoring_rule"
                        + " WHERE rule_code = :ruleCode AND deleted_at IS NULL"
                        + " ORDER BY rule_version DESC LIMIT 1")
                .param("ruleCode", ruleCode)
                .query(rowMapper)
                .optional();
    }

    /** 该编码的未删草稿（正常最多一行；多行时取版本号最大者）。 */
    public Optional<Rule> findDraftByCode(String ruleCode) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM scoring_rule"
                        + " WHERE rule_code = :ruleCode AND state = 'DRAFT' AND deleted_at IS NULL"
                        + " ORDER BY rule_version DESC LIMIT 1")
                .param("ruleCode", ruleCode)
                .query(rowMapper)
                .optional();
    }

    /** 该编码是否存在任意未删行（任意状态/版本）。 */
    public boolean existsCode(String ruleCode) {
        Long count = jdbc.sql("SELECT count(*) FROM scoring_rule WHERE rule_code = :ruleCode AND deleted_at IS NULL")
                .param("ruleCode", ruleCode)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    /** 该编码当前最大版本号（未删）；无行返回 0。 */
    public int maxVersion(String ruleCode) {
        Integer max = jdbc.sql("SELECT COALESCE(max(rule_version), 0) FROM scoring_rule"
                        + " WHERE rule_code = :ruleCode AND deleted_at IS NULL")
                .param("ruleCode", ruleCode)
                .query(Integer.class)
                .single();
        return max == null ? 0 : max;
    }

    /** 新建草稿行（state=DRAFT、is_current=false、version=0）。 */
    public Rule insert(RuleInput in, int ruleVersion, Long userId) {
        return jdbc.sql("""
                        INSERT INTO scoring_rule
                            (rule_code, rule_version, title, rule_text, level, issue_type, standard_version_id,
                             clause_id, scoring_unit, calc_mode, unit_points, range_min, range_max, step_tiers,
                             max_points, stackable, state, is_current, effective_from, effective_to, source_note,
                             version, created_by, updated_by)
                        VALUES (:ruleCode, :ruleVersion, :title, :ruleText, :level, :issueType, :standardVersionId,
                             :clauseId, :scoringUnit, :calcMode, :unitPoints, :rangeMin, :rangeMax,
                             CAST(:stepTiers AS jsonb), :maxPoints, :stackable, 'DRAFT', false, :effectiveFrom,
                             :effectiveTo, :sourceNote, 0, :userId, :userId)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("ruleCode", in.ruleCode())
                .param("ruleVersion", ruleVersion)
                .param("title", in.title())
                .param("ruleText", in.ruleText() == null ? "" : in.ruleText())
                .param("level", in.level().name())
                .param("issueType", in.issueType() == null ? "" : in.issueType())
                .param("standardVersionId", in.standardVersionId(), Types.BIGINT)
                .param("clauseId", in.clauseId(), Types.BIGINT)
                .param("scoringUnit", in.scoringUnit().name())
                .param("calcMode", in.calcMode().name())
                .param("unitPoints", in.unitPoints(), Types.NUMERIC)
                .param("rangeMin", in.rangeMin(), Types.NUMERIC)
                .param("rangeMax", in.rangeMax(), Types.NUMERIC)
                .param("stepTiers", RuleJson.toStepTiersJson(objectMapper, in.stepTiers()), Types.VARCHAR)
                .param("maxPoints", in.maxPoints(), Types.NUMERIC)
                .param("stackable", in.stackable())
                .param("effectiveFrom", in.effectiveFrom(), Types.DATE)
                .param("effectiveTo", in.effectiveTo(), Types.DATE)
                .param("sourceNote", in.sourceNote() == null ? "" : in.sourceNote())
                .param("userId", userId, Types.BIGINT)
                .query(rowMapper)
                .single();
    }

    /**
     * 乐观锁更新草稿：仅 {@code state='DRAFT' AND version=:expectedVersion} 可改，version+1。
     * 返回空表示版本不匹配、状态已变化或记录不存在。
     */
    public Optional<Rule> updateDraft(long id, int expectedVersion, RuleInput in, Long userId) {
        return jdbc.sql("""
                        UPDATE scoring_rule
                           SET title = :title,
                               rule_text = :ruleText,
                               level = :level,
                               issue_type = :issueType,
                               standard_version_id = :standardVersionId,
                               clause_id = :clauseId,
                               scoring_unit = :scoringUnit,
                               calc_mode = :calcMode,
                               unit_points = :unitPoints,
                               range_min = :rangeMin,
                               range_max = :rangeMax,
                               step_tiers = CAST(:stepTiers AS jsonb),
                               max_points = :maxPoints,
                               stackable = :stackable,
                               effective_from = :effectiveFrom,
                               effective_to = :effectiveTo,
                               source_note = :sourceNote,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND state = 'DRAFT' AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("title", in.title())
                .param("ruleText", in.ruleText() == null ? "" : in.ruleText())
                .param("level", in.level().name())
                .param("issueType", in.issueType() == null ? "" : in.issueType())
                .param("standardVersionId", in.standardVersionId(), Types.BIGINT)
                .param("clauseId", in.clauseId(), Types.BIGINT)
                .param("scoringUnit", in.scoringUnit().name())
                .param("calcMode", in.calcMode().name())
                .param("unitPoints", in.unitPoints(), Types.NUMERIC)
                .param("rangeMin", in.rangeMin(), Types.NUMERIC)
                .param("rangeMax", in.rangeMax(), Types.NUMERIC)
                .param("stepTiers", RuleJson.toStepTiersJson(objectMapper, in.stepTiers()), Types.VARCHAR)
                .param("maxPoints", in.maxPoints(), Types.NUMERIC)
                .param("stackable", in.stackable())
                .param("effectiveFrom", in.effectiveFrom(), Types.DATE)
                .param("effectiveTo", in.effectiveTo(), Types.DATE)
                .param("sourceNote", in.sourceNote() == null ? "" : in.sourceNote())
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(rowMapper)
                .optional();
    }

    /**
     * 把同编码“当前生效”的旧版本置为 DISABLED（不改旧行 version、不改旧行 snapshot，仅清 is_current）。
     * 用于发布新版本前的让位；并发由唯一索引 ukp_scoring_rule_current 兜底。
     */
    public int disableCurrentByCode(String ruleCode, Long userId) {
        return jdbc.sql("""
                        UPDATE scoring_rule
                           SET state = 'DISABLED', is_current = false, updated_by = :userId, updated_at = now()
                         WHERE rule_code = :ruleCode AND state = 'PUBLISHED' AND is_current AND deleted_at IS NULL
                        """)
                .param("userId", userId, Types.BIGINT)
                .param("ruleCode", ruleCode)
                .update();
    }

    /** 发布草稿：state→PUBLISHED、is_current=true、写 snapshot 与发布/复核审计字段，version+1。 */
    public Optional<Rule> markPublished(long id, int expectedVersion, String snapshotJson, Long userId) {
        return jdbc.sql("""
                        UPDATE scoring_rule
                           SET state = 'PUBLISHED',
                               is_current = true,
                               published_at = now(),
                               published_by = :userId,
                               reviewed_at = now(),
                               reviewed_by = :userId,
                               snapshot = CAST(:snapshot AS jsonb),
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND state = 'DRAFT' AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("snapshot", snapshotJson, Types.VARCHAR)
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(rowMapper)
                .optional();
    }

    /** 人工停用当前生效版本：state→DISABLED、is_current=false，version+1。 */
    public Optional<Rule> disable(long id, int expectedVersion, Long userId) {
        return jdbc.sql("""
                        UPDATE scoring_rule
                           SET state = 'DISABLED',
                               is_current = false,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND state = 'PUBLISHED'
                           AND is_current AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(rowMapper)
                .optional();
    }

    /** 逻辑删除草稿：deleted_at=now()、version+1；仅 state='DRAFT' 可删。 */
    public Optional<Rule> softDelete(long id, int expectedVersion, Long userId) {
        return jdbc.sql("""
                        UPDATE scoring_rule
                           SET deleted_at = now(),
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND state = 'DRAFT' AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(rowMapper)
                .optional();
    }

    public List<Rule> search(String keyword, String state, String level, Long clauseId,
                             boolean onlyPublishedCurrent, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(keyword, state, level, clauseId, onlyPublishedCurrent, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM scoring_rule" + where
                        + " ORDER BY updated_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(rowMapper)
                .list();
    }

    public long count(String keyword, String state, String level, Long clauseId, boolean onlyPublishedCurrent) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(keyword, state, level, clauseId, onlyPublishedCurrent, params);
        Long total = jdbc.sql("SELECT count(*) FROM scoring_rule" + where)
                .params(params)
                .query(Long.class)
                .single();
        return total == null ? 0 : total;
    }

    private static String buildWhere(String keyword, String state, String level, Long clauseId,
                                     boolean onlyPublishedCurrent, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        if (onlyPublishedCurrent) {
            where.append(" AND state = 'PUBLISHED' AND is_current");
        } else if (state != null && !state.isBlank()) {
            where.append(" AND state = :state");
            params.put("state", state.trim());
        }
        if (clauseId != null) {
            where.append(" AND clause_id = :clauseId");
            params.put("clauseId", clauseId);
        }
        if (level != null && !level.isBlank()) {
            where.append(" AND level = :level");
            params.put("level", level.trim());
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (rule_code ILIKE :keyword OR title ILIKE :keyword OR issue_type ILIKE :keyword)");
            params.put("keyword", "%" + escapeLike(keyword.trim()) + "%");
        }
        return where.toString();
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
