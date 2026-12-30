package com.sae.kb.infra;

import com.sae.kb.domain.DocumentEffectStatus;
import com.sae.kb.domain.LifecycleState;
import com.sae.kb.domain.SourceType;
import com.sae.kb.domain.VersionEffectStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** standard_document 表的数据访问（唯一索引 ukp_standard_document_no 兜底标准编号不重复）。 */
@Repository
public class StandardDocumentRepository {

    public static final String COLUMNS = "id, name, standard_no, issuing_body, publish_date, effective_date,"
            + " standard_level, industry_code, scope, source_url, source_type, lifecycle_state, effect_status,"
            + " is_custom_unverified, superseded_by_document_id, version, created_by, updated_by, created_at, updated_at";

    /** 题录行。 */
    public record DocumentRow(
            long id, String name, String standardNo, String issuingBody, LocalDate publishDate, LocalDate effectiveDate,
            String standardLevel, String industryCode, String scope, String sourceUrl, SourceType sourceType,
            LifecycleState lifecycleState, DocumentEffectStatus effectStatus, boolean isCustomUnverified,
            Long supersededByDocumentId, int version, Long createdBy, Long updatedBy,
            OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    /** 列表页用的“当前版本”摘要（LEFT JOIN standard_version is_current）。 */
    public record CurrentVersionRow(
            long versionId, String versionLabel, VersionEffectStatus effectStatus, boolean isCurrent,
            OffsetDateTime publishedAt, Integer publishedClauseCount, LocalDate effectiveDate) {
    }

    /** 列表页行：题录 + 当前版本摘要（可空）+ 版本总数。 */
    public record DocumentSummary(DocumentRow document, CurrentVersionRow currentVersion, int versionCount) {
    }

    /** 列表查询条件：非 ADMIN 只允许看已发布/已停用的文档（见 app 层可见性规则）。 */
    public record ListCriteria(boolean admin, String keyword, String sourceType, String effectStatus,
                               boolean includeInactive, int limit, long offset) {
    }

    private static final RowMapper<DocumentRow> DOCUMENT_MAPPER = (rs, rowNum) -> new DocumentRow(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("standard_no"),
            rs.getString("issuing_body"),
            rs.getObject("publish_date", LocalDate.class),
            rs.getObject("effective_date", LocalDate.class),
            rs.getString("standard_level"),
            rs.getString("industry_code"),
            rs.getString("scope"),
            rs.getString("source_url"),
            SourceType.valueOf(rs.getString("source_type")),
            LifecycleState.valueOf(rs.getString("lifecycle_state")),
            DocumentEffectStatus.valueOf(rs.getString("effect_status")),
            rs.getBoolean("is_custom_unverified"),
            rs.getObject("superseded_by_document_id", Long.class),
            rs.getInt("version"),
            rs.getObject("created_by", Long.class),
            rs.getObject("updated_by", Long.class),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    public StandardDocumentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<DocumentRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM standard_document WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(DOCUMENT_MAPPER)
                .optional();
    }

    /** 标准编号是否已被其它未删除题录占用（excludeId 为 null 表示新建）。 */
    public boolean existsByStandardNo(String standardNo, Long excludeId) {
        String sql = "SELECT count(*) FROM standard_document WHERE standard_no = :standardNo AND deleted_at IS NULL"
                + (excludeId == null ? "" : " AND id <> :excludeId");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("standardNo", standardNo);
        if (excludeId != null) {
            params.put("excludeId", excludeId);
        }
        Long count = jdbc.sql(sql).params(params).query(Long.class).single();
        return count != null && count > 0;
    }

    public DocumentRow insert(String name, String standardNo, String issuingBody, LocalDate publishDate,
                              LocalDate effectiveDate, String standardLevel, String industryCode, String scope,
                              String sourceUrl, SourceType sourceType, boolean isCustomUnverified, Long userId) {
        return jdbc.sql("""
                        INSERT INTO standard_document
                            (name, standard_no, issuing_body, publish_date, effective_date, standard_level,
                             industry_code, scope, source_url, source_type, lifecycle_state, effect_status,
                             is_custom_unverified, version, created_by, updated_by)
                        VALUES (:name, :standardNo, :issuingBody, :publishDate, :effectiveDate, :standardLevel,
                                :industryCode, :scope, :sourceUrl, :sourceType, 'DRAFT', 'NOT_EFFECTIVE',
                                :isCustomUnverified, 0, :userId, :userId)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("name", name)
                .param("standardNo", standardNo)
                .param("issuingBody", issuingBody)
                .param("publishDate", publishDate, Types.DATE)
                .param("effectiveDate", effectiveDate, Types.DATE)
                .param("standardLevel", standardLevel)
                .param("industryCode", industryCode)
                .param("scope", scope)
                .param("sourceUrl", sourceUrl)
                .param("sourceType", sourceType.name())
                .param("isCustomUnverified", isCustomUnverified)
                .param("userId", userId, Types.BIGINT)
                .query(DOCUMENT_MAPPER)
                .single();
    }

    /** 乐观锁更新题录字段（WHERE version = :expectedVersion）；返回空表示版本不匹配或记录不存在。 */
    public Optional<DocumentRow> update(long id, int expectedVersion, String name, String standardNo,
                                        String issuingBody, LocalDate publishDate, LocalDate effectiveDate,
                                        String standardLevel, String industryCode, String scope, String sourceUrl,
                                        Long userId) {
        return jdbc.sql("""
                        UPDATE standard_document
                           SET name = :name,
                               standard_no = :standardNo,
                               issuing_body = :issuingBody,
                               publish_date = :publishDate,
                               effective_date = :effectiveDate,
                               standard_level = :standardLevel,
                               industry_code = :industryCode,
                               scope = :scope,
                               source_url = :sourceUrl,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("name", name)
                .param("standardNo", standardNo)
                .param("issuingBody", issuingBody)
                .param("publishDate", publishDate, Types.DATE)
                .param("effectiveDate", effectiveDate, Types.DATE)
                .param("standardLevel", standardLevel)
                .param("industryCode", industryCode)
                .param("scope", scope)
                .param("sourceUrl", sourceUrl)
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(DOCUMENT_MAPPER)
                .optional();
    }

    /** 版本发布：题录转为已发布 + 生效；清掉“被替代指向”。 */
    public void markPublished(long documentId) {
        jdbc.sql("""
                        UPDATE standard_document
                           SET lifecycle_state = 'PUBLISHED',
                               effect_status = 'EFFECTIVE',
                               superseded_by_document_id = NULL,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("id", documentId)
                .update();
    }

    /** 当前版本被废止/替代后：题录转为已停用 + 同步效力状态；SUPERSEDE 时记录替代文档。 */
    public void markDeactivated(long documentId, DocumentEffectStatus effectStatus, Long supersededByDocumentId) {
        jdbc.sql("""
                        UPDATE standard_document
                           SET lifecycle_state = 'DISABLED',
                               effect_status = :effectStatus,
                               superseded_by_document_id = :supersededBy,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("effectStatus", effectStatus.name())
                .param("supersededBy", supersededByDocumentId, Types.BIGINT)
                .param("id", documentId)
                .update();
    }

    public long count(ListCriteria c) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(c, params);
        Long total = jdbc.sql("SELECT count(*) FROM standard_document d" + where)
                .params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    public List<DocumentSummary> search(ListCriteria c) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(c, params);
        params.put("limit", c.limit());
        params.put("offset", c.offset());
        String sql = """
                SELECT d.id, d.name, d.standard_no, d.issuing_body, d.publish_date, d.effective_date,
                       d.standard_level, d.industry_code, d.scope, d.source_url, d.source_type, d.lifecycle_state,
                       d.effect_status, d.is_custom_unverified, d.superseded_by_document_id, d.version,
                       d.created_by, d.updated_by, d.created_at, d.updated_at,
                       cv.id AS cv_id, cv.version_label AS cv_label, cv.effect_status AS cv_effect,
                       cv.is_current AS cv_is_current, cv.published_at AS cv_published_at,
                       cv.published_clause_count AS cv_published_clause_count,
                       cv.effective_date AS cv_effective_date,
                       (SELECT count(*) FROM standard_version sv
                         WHERE sv.document_id = d.id AND sv.deleted_at IS NULL) AS version_count
                  FROM standard_document d
                  LEFT JOIN standard_version cv
                    ON cv.document_id = d.id AND cv.is_current AND cv.deleted_at IS NULL
                """ + where + " ORDER BY d.updated_at DESC, d.id DESC LIMIT :limit OFFSET :offset";
        return jdbc.sql(sql).params(params).query(StandardDocumentRepository::mapSummary).list();
    }

    private static DocumentSummary mapSummary(ResultSet rs, int rowNum) throws SQLException {
        DocumentRow document = DOCUMENT_MAPPER.mapRow(rs, rowNum);
        Long cvId = rs.getObject("cv_id", Long.class);
        CurrentVersionRow current = null;
        if (cvId != null) {
            current = new CurrentVersionRow(
                    cvId,
                    rs.getString("cv_label"),
                    VersionEffectStatus.valueOf(rs.getString("cv_effect")),
                    rs.getBoolean("cv_is_current"),
                    rs.getObject("cv_published_at", OffsetDateTime.class),
                    rs.getObject("cv_published_clause_count", Integer.class),
                    rs.getObject("cv_effective_date", LocalDate.class));
        }
        int versionCount = rs.getInt("version_count");
        return new DocumentSummary(document, current, versionCount);
    }

    private static String buildWhere(ListCriteria c, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE d.deleted_at IS NULL");
        List<String> conditions = new ArrayList<>();
        if (c.keyword() != null && !c.keyword().isBlank()) {
            conditions.add("(d.name ILIKE :keyword OR d.standard_no ILIKE :keyword OR d.issuing_body ILIKE :keyword)");
            params.put("keyword", "%" + escapeLike(c.keyword().trim()) + "%");
        }
        if (c.sourceType() != null) {
            conditions.add("d.source_type = :sourceType");
            params.put("sourceType", c.sourceType());
        }
        if (c.admin()) {
            // ADMIN：全部未删除题录；显式传 effectStatus 才过滤
            if (c.effectStatus() != null) {
                conditions.add("d.effect_status = :effectStatus");
                params.put("effectStatus", c.effectStatus());
            }
        } else {
            // 非 ADMIN：草稿题录永不可见；已发布/已停用题录按效力状态过滤
            conditions.add("d.lifecycle_state IN ('PUBLISHED', 'DISABLED')");
            if (c.effectStatus() != null) {
                conditions.add("d.effect_status = :effectStatus");
                params.put("effectStatus", c.effectStatus());
            } else if (c.includeInactive()) {
                conditions.add("d.effect_status IN ('EFFECTIVE', 'REPEALED', 'SUPERSEDED')");
            } else {
                conditions.add("d.effect_status = 'EFFECTIVE'");
            }
        }
        for (String cond : conditions) {
            where.append(" AND ").append(cond);
        }
        return where.toString();
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
