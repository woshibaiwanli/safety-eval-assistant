package com.sae.kb.infra;

import com.sae.kb.domain.Anchor;
import com.sae.kb.domain.ClauseStatus;
import com.sae.kb.domain.Mandatory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * kb_clause 表的数据访问。
 *
 * <p>唯一索引 ukp_kb_clause_no (standard_version_id, clause_no) WHERE deleted_at IS NULL：软删后同名可再插入。
 * domain_tags / anchors 是 jsonb，由 {@link KbJson} 在行映射时做对象转换（列统一 ::text 取回）。</p>
 */
@Repository
public class KbClauseRepository {

    /** 列清单（含 jsonb 列转文本）；SELECT 与 RETURNING 共用。 */
    public static final String COLUMNS = "id, standard_version_id, document_id, clause_no, clause_path, title,"
            + " text_content, text_hash, clause_level, mandatory, industry_code,"
            + " domain_tags::text AS domain_tags, anchors::text AS anchors, status, prev_clause_id, sort_no,"
            + " version, created_by, updated_by, created_at, updated_at";

    /** 条款行（jsonb 列已转成对象）。 */
    public record ClauseRow(
            long id, long standardVersionId, long documentId, String clauseNo, String clausePath, String title,
            String textContent, String textHash, int clauseLevel, Mandatory mandatory, String industryCode,
            List<String> domainTags, List<Anchor> anchors, ClauseStatus status, Long prevClauseId, int sortNo,
            int version, Long createdBy, Long updatedBy, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    private final JdbcClient jdbc;
    private final KbJson kbJson;
    private final RowMapper<ClauseRow> rowMapper;

    public KbClauseRepository(JdbcClient jdbc, KbJson kbJson) {
        this.jdbc = jdbc;
        this.kbJson = kbJson;
        this.rowMapper = this::mapRow;
    }

    private ClauseRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ClauseRow(
                rs.getLong("id"),
                rs.getLong("standard_version_id"),
                rs.getLong("document_id"),
                rs.getString("clause_no"),
                rs.getString("clause_path"),
                rs.getString("title"),
                rs.getString("text_content"),
                rs.getString("text_hash"),
                rs.getInt("clause_level"),
                Mandatory.valueOf(rs.getString("mandatory")),
                rs.getString("industry_code"),
                kbJson.fromJsonStringList(rs.getString("domain_tags")),
                kbJson.fromJsonAnchors(rs.getString("anchors")),
                ClauseStatus.valueOf(rs.getString("status")),
                rs.getObject("prev_clause_id", Long.class),
                rs.getInt("sort_no"),
                rs.getInt("version"),
                rs.getObject("created_by", Long.class),
                rs.getObject("updated_by", Long.class),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    public Optional<ClauseRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM kb_clause WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    /** 某版本全部未删除条款（按 sort_no, id 排序；发布校验/发布/重建切片用）。 */
    public List<ClauseRow> listByVersion(long versionId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM kb_clause"
                        + " WHERE standard_version_id = :versionId AND deleted_at IS NULL ORDER BY sort_no, id")
                .param("versionId", versionId)
                .query(rowMapper)
                .list();
    }

    public List<ClauseRow> search(long versionId, String keyword, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("versionId", versionId);
        String where = buildWhere(keyword, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM kb_clause" + where
                        + " ORDER BY sort_no, id LIMIT :limit OFFSET :offset")
                .params(params)
                .query(rowMapper)
                .list();
    }

    public long count(long versionId, String keyword) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("versionId", versionId);
        String where = buildWhere(keyword, params);
        Long total = jdbc.sql("SELECT count(*) FROM kb_clause" + where).params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    public int countByVersion(long versionId) {
        Long count = jdbc.sql("SELECT count(*) FROM kb_clause WHERE standard_version_id = :versionId AND deleted_at IS NULL")
                .param("versionId", versionId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count.intValue();
    }

    /** 版本内某条款号是否已被占用（excludeId 为 null 表示不含排除项）。 */
    public boolean existsClauseNo(long versionId, String clauseNo, Long excludeId) {
        String sql = "SELECT count(*) FROM kb_clause WHERE standard_version_id = :versionId"
                + " AND clause_no = :clauseNo AND deleted_at IS NULL"
                + (excludeId == null ? "" : " AND id <> :excludeId");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("versionId", versionId);
        params.put("clauseNo", clauseNo);
        if (excludeId != null) {
            params.put("excludeId", excludeId);
        }
        Long count = jdbc.sql(sql).params(params).query(Long.class).single();
        return count != null && count > 0;
    }

    public Optional<ClauseRow> findByVersionAndClauseNo(long versionId, String clauseNo) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM kb_clause WHERE standard_version_id = :versionId"
                        + " AND clause_no = :clauseNo AND deleted_at IS NULL")
                .param("versionId", versionId)
                .param("clauseNo", clauseNo)
                .query(rowMapper)
                .optional();
    }

    public int maxSortNo(long versionId) {
        Integer max = jdbc.sql("SELECT coalesce(max(sort_no), 0) FROM kb_clause"
                        + " WHERE standard_version_id = :versionId AND deleted_at IS NULL")
                .param("versionId", versionId)
                .query(Integer.class)
                .single();
        return max == null ? 0 : max;
    }

    public ClauseRow insert(long versionId, long documentId, String clauseNo, String clausePath, String title,
                            String textContent, String textHash, int clauseLevel, Mandatory mandatory,
                            String industryCode, List<String> domainTags, List<Anchor> anchors,
                            ClauseStatus status, Long prevClauseId, int sortNo, Long userId) {
        return jdbc.sql("""
                        INSERT INTO kb_clause
                            (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash,
                             clause_level, mandatory, industry_code, domain_tags, anchors, status, prev_clause_id,
                             sort_no, version, created_by, updated_by)
                        VALUES (:versionId, :documentId, :clauseNo, :clausePath, :title, :textContent, :textHash,
                                :clauseLevel, :mandatory, :industryCode, CAST(:domainTags AS jsonb),
                                CAST(:anchors AS jsonb), :status, :prevClauseId, :sortNo, 0, :userId, :userId)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("versionId", versionId)
                .param("documentId", documentId)
                .param("clauseNo", clauseNo)
                .param("clausePath", clausePath)
                .param("title", title)
                .param("textContent", textContent)
                .param("textHash", textHash)
                .param("clauseLevel", clauseLevel)
                .param("mandatory", mandatory.name())
                .param("industryCode", industryCode)
                .param("domainTags", kbJson.toJsonStringList(domainTags))
                .param("anchors", kbJson.toJsonAnchors(anchors))
                .param("status", status.name())
                .param("prevClauseId", prevClauseId, Types.BIGINT)
                .param("sortNo", sortNo)
                .param("userId", userId, Types.BIGINT)
                .query(rowMapper)
                .single();
    }

    /** 乐观锁更新条款可编辑字段（WHERE version = :expectedVersion）；返回空表示版本不匹配或记录不存在/已删。 */
    public Optional<ClauseRow> update(long id, int expectedVersion, String clauseNo, String clausePath, String title,
                                      String textContent, String textHash, int clauseLevel, Mandatory mandatory,
                                      String industryCode, List<String> domainTags, List<Anchor> anchors,
                                      Long userId) {
        return jdbc.sql("""
                        UPDATE kb_clause
                           SET clause_no = :clauseNo,
                               clause_path = :clausePath,
                               title = :title,
                               text_content = :textContent,
                               text_hash = :textHash,
                               clause_level = :clauseLevel,
                               mandatory = :mandatory,
                               industry_code = :industryCode,
                               domain_tags = CAST(:domainTags AS jsonb),
                               anchors = CAST(:anchors AS jsonb),
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("clauseNo", clauseNo)
                .param("clausePath", clausePath)
                .param("title", title)
                .param("textContent", textContent)
                .param("textHash", textHash)
                .param("clauseLevel", clauseLevel)
                .param("mandatory", mandatory.name())
                .param("industryCode", industryCode)
                .param("domainTags", kbJson.toJsonStringList(domainTags))
                .param("anchors", kbJson.toJsonAnchors(anchors))
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(rowMapper)
                .optional();
    }

    /** 乐观锁软删（WHERE version = :expectedVersion）；返回空表示版本不匹配或记录不存在/已删。 */
    public Optional<Long> softDelete(long id, int expectedVersion, Long userId) {
        return jdbc.sql("""
                        UPDATE kb_clause
                           SET deleted_at = now(),
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING id
                        """)
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(Long.class)
                .optional();
    }

    /** 不带版本校验的软删（合并时把下一条并入后删除用）。 */
    public int softDeleteById(long id, Long userId) {
        return jdbc.sql("""
                        UPDATE kb_clause
                           SET deleted_at = now(),
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .update();
    }

    /** 软删某版本全部未删除条款（重新解析时替换旧条款）。 */
    public int softDeleteByVersion(long versionId, Long userId) {
        return jdbc.sql("""
                        UPDATE kb_clause
                           SET deleted_at = now(),
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE standard_version_id = :versionId AND deleted_at IS NULL
                        """)
                .param("userId", userId, Types.BIGINT)
                .param("versionId", versionId)
                .update();
    }

    /** 把 sort_no 大于指定值的条款整体后移 1（拆分插入新条款用）。 */
    public int shiftSortNoAfter(long versionId, int sortNo) {
        return jdbc.sql("""
                        UPDATE kb_clause SET sort_no = sort_no + 1
                         WHERE standard_version_id = :versionId AND sort_no > :sortNo AND deleted_at IS NULL
                        """)
                .param("versionId", versionId)
                .param("sortNo", sortNo)
                .update();
    }

    /** 重排版本内全部未删除条款：按 (sort_no, id) 顺序重新编号 sort_no = 1..n。 */
    public void renumber(long versionId) {
        jdbc.sql("""
                        UPDATE kb_clause c
                           SET sort_no = r.rn
                          FROM (SELECT id, row_number() OVER (ORDER BY sort_no, id) AS rn
                                  FROM kb_clause
                                 WHERE standard_version_id = :versionId AND deleted_at IS NULL) r
                         WHERE c.id = r.id AND c.sort_no <> r.rn
                        """)
                .param("versionId", versionId)
                .update();
    }

    /** 发布/停用联动：把某版本全部条款状态改为 CURRENT / INVALID。 */
    public int updateStatusByVersion(long versionId, ClauseStatus status) {
        return jdbc.sql("""
                        UPDATE kb_clause SET status = :status, updated_at = now()
                         WHERE standard_version_id = :versionId AND deleted_at IS NULL
                        """)
                .param("status", status.name())
                .param("versionId", versionId)
                .update();
    }

    /**
     * 批量打标签：overwrite=true 命中全部未删除条款；false 只命中 domain_tags 为空数组的条款。
     * 命中的条款写入 domain_tags、必要时写 industry_code，并 version+1。
     *
     * @return 命中并更新的条款数
     */
    public int applyTags(long versionId, List<String> domainTags, String industryCode, boolean overwrite, Long userId) {
        return jdbc.sql("""
                        UPDATE kb_clause
                           SET domain_tags = CAST(:domainTags AS jsonb),
                               industry_code = CASE WHEN CAST(:industryCode AS varchar) IS NULL
                                                    THEN industry_code
                                                    ELSE CAST(:industryCode AS varchar) END,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE standard_version_id = :versionId AND deleted_at IS NULL
                           AND (CAST(:overwrite AS boolean) OR domain_tags = '[]'::jsonb)
                        """)
                .param("domainTags", kbJson.toJsonStringList(domainTags))
                .param("industryCode", industryCode, Types.VARCHAR)
                .param("overwrite", overwrite)
                .param("userId", userId, Types.BIGINT)
                .param("versionId", versionId)
                .update();
    }

    /** 复制源版本的全部未删除条款到目标新版本（basedOn 新版本用）。 */
    public int copyClauses(long sourceVersionId, long targetVersionId, long documentId, Long userId) {
        return jdbc.sql("""
                        INSERT INTO kb_clause
                            (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash,
                             clause_level, mandatory, industry_code, domain_tags, anchors, status, prev_clause_id,
                             sort_no, version, created_by, updated_by)
                        SELECT :targetVersionId, :documentId, clause_no, clause_path, title, text_content, text_hash,
                               clause_level, mandatory, industry_code, domain_tags, anchors, 'DRAFT', id,
                               sort_no, 0, :userId, :userId
                          FROM kb_clause
                         WHERE standard_version_id = :sourceVersionId AND deleted_at IS NULL
                         ORDER BY sort_no, id
                        """)
                .param("targetVersionId", targetVersionId)
                .param("documentId", documentId)
                .param("userId", userId, Types.BIGINT)
                .param("sourceVersionId", sourceVersionId)
                .update();
    }

    private static String buildWhere(String keyword, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE standard_version_id = :versionId AND deleted_at IS NULL");
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (clause_no ILIKE :keyword OR title ILIKE :keyword OR text_content ILIKE :keyword)");
            params.put("keyword", "%" + escapeLike(keyword.trim()) + "%");
        }
        return where.toString();
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
