package com.sae.kb.infra;

import com.sae.kb.domain.ParseState;
import com.sae.kb.domain.VersionEffectStatus;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * standard_version 表的数据访问。
 *
 * <p>唯一索引：ukp_standard_version_label / ukp_standard_version_no（同题录内版本标识、版本号不重复）、
 * ukp_standard_version_current（同题录同一时刻最多一个 is_current）。发布新版本时必须先把旧 current 置
 * is_current=false，再把新版本置 true，否则会撞唯一索引。</p>
 */
@Repository
public class StandardVersionRepository {

    public static final String COLUMNS = "id, document_id, version_label, version_no, effect_status, is_current,"
            + " is_custom_unverified, effective_date, reviewer_name, reviewer_date, published_note,"
            + " based_on_version_id, source_file_id, source_file_name, source_sha256, source_page_count,"
            + " parse_state, parse_error_code, parse_error_message, published_at, published_by,"
            + " published_clause_count, index_version, embedding_model_id, chunk_count, superseded_by_version_id,"
            + " version, created_by, updated_by, created_at, updated_at";

    /** 版本行（不含 snapshot jsonb，避免大字段拖慢列表；需要时由测试直查 SQL）。 */
    public record VersionRow(
            long id, long documentId, String versionLabel, int versionNo, VersionEffectStatus effectStatus,
            boolean isCurrent, boolean isCustomUnverified, LocalDate effectiveDate, String reviewerName,
            LocalDate reviewerDate, String publishedNote, Long basedOnVersionId, Long sourceFileId,
            String sourceFileName, String sourceSha256, Integer sourcePageCount, ParseState parseState,
            String parseErrorCode, String parseErrorMessage, OffsetDateTime publishedAt, Long publishedBy,
            Integer publishedClauseCount, String indexVersion, String embeddingModelId, Integer chunkCount,
            Long supersededByVersionId, int version, Long createdBy, Long updatedBy,
            OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    private static final RowMapper<VersionRow> ROW_MAPPER = (rs, rowNum) -> new VersionRow(
            rs.getLong("id"),
            rs.getLong("document_id"),
            rs.getString("version_label"),
            rs.getInt("version_no"),
            VersionEffectStatus.valueOf(rs.getString("effect_status")),
            rs.getBoolean("is_current"),
            rs.getBoolean("is_custom_unverified"),
            rs.getObject("effective_date", LocalDate.class),
            rs.getString("reviewer_name"),
            rs.getObject("reviewer_date", LocalDate.class),
            rs.getString("published_note"),
            rs.getObject("based_on_version_id", Long.class),
            rs.getObject("source_file_id", Long.class),
            rs.getString("source_file_name"),
            rs.getString("source_sha256"),
            rs.getObject("source_page_count", Integer.class),
            ParseState.valueOf(rs.getString("parse_state")),
            rs.getString("parse_error_code"),
            rs.getString("parse_error_message"),
            rs.getObject("published_at", OffsetDateTime.class),
            rs.getObject("published_by", Long.class),
            rs.getObject("published_clause_count", Integer.class),
            rs.getString("index_version"),
            rs.getString("embedding_model_id"),
            rs.getObject("chunk_count", Integer.class),
            rs.getObject("superseded_by_version_id", Long.class),
            rs.getInt("version"),
            rs.getObject("created_by", Long.class),
            rs.getObject("updated_by", Long.class),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    public StandardVersionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<VersionRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM standard_version WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 某题录全部未删除版本（按版本号倒序）。 */
    public List<VersionRow> findByDocumentId(long documentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM standard_version"
                        + " WHERE document_id = :documentId AND deleted_at IS NULL ORDER BY version_no DESC, id DESC")
                .param("documentId", documentId)
                .query(ROW_MAPPER)
                .list();
    }

    /** 某题录已发布过的版本（published_at 非空；非 ADMIN 只能看到这些）。 */
    public List<VersionRow> findPublishedByDocumentId(long documentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM standard_version"
                        + " WHERE document_id = :documentId AND published_at IS NOT NULL AND deleted_at IS NULL"
                        + " ORDER BY version_no DESC, id DESC")
                .param("documentId", documentId)
                .query(ROW_MAPPER)
                .list();
    }

    /** 某题录当前的“当前版本”（is_current；同一题录最多一个）。 */
    public Optional<VersionRow> findCurrentByDocument(long documentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM standard_version"
                        + " WHERE document_id = :documentId AND is_current AND deleted_at IS NULL")
                .param("documentId", documentId)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 某题录待发布的草稿版本（同一题录最多一个草稿）。 */
    public Optional<VersionRow> findDraftByDocument(long documentId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM standard_version"
                        + " WHERE document_id = :documentId AND effect_status = 'DRAFT' AND deleted_at IS NULL"
                        + " ORDER BY id LIMIT 1")
                .param("documentId", documentId)
                .query(ROW_MAPPER)
                .optional();
    }

    public boolean existsLabel(long documentId, String versionLabel) {
        Long count = jdbc.sql("SELECT count(*) FROM standard_version"
                        + " WHERE document_id = :documentId AND version_label = :label AND deleted_at IS NULL")
                .param("documentId", documentId)
                .param("label", versionLabel)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    public int maxVersionNo(long documentId) {
        Integer max = jdbc.sql("SELECT coalesce(max(version_no), 0) FROM standard_version"
                        + " WHERE document_id = :documentId AND deleted_at IS NULL")
                .param("documentId", documentId)
                .query(Integer.class)
                .single();
        return max == null ? 0 : max;
    }

    public int countByDocument(long documentId) {
        Long count = jdbc.sql("SELECT count(*) FROM standard_version WHERE document_id = :documentId AND deleted_at IS NULL")
                .param("documentId", documentId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count.intValue();
    }

    public VersionRow insert(long documentId, String versionLabel, int versionNo, boolean isCustomUnverified,
                             LocalDate effectiveDate, Long basedOnVersionId, Long createdBy) {
        return jdbc.sql("""
                        INSERT INTO standard_version
                            (document_id, version_label, version_no, effect_status, is_current, is_custom_unverified,
                             effective_date, reviewer_name, published_note, based_on_version_id, parse_state,
                             created_by, updated_by)
                        VALUES (:documentId, :versionLabel, :versionNo, 'DRAFT', false, :isCustomUnverified,
                                :effectiveDate, '', '', :basedOnVersionId, 'NOT_PARSED',
                                :createdBy, :createdBy)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("documentId", documentId)
                .param("versionLabel", versionLabel)
                .param("versionNo", versionNo)
                .param("isCustomUnverified", isCustomUnverified)
                .param("effectiveDate", effectiveDate, Types.DATE)
                .param("basedOnVersionId", basedOnVersionId, Types.BIGINT)
                .param("createdBy", createdBy, Types.BIGINT)
                .query(ROW_MAPPER)
                .single();
    }

    /** 草稿版本信息更新（reviewerName / reviewerDate / effectiveDate / note→published_note）；WHERE version 乐观锁。 */
    public Optional<VersionRow> updateDraftFields(long id, int expectedVersion, String reviewerName,
                                                  LocalDate reviewerDate, LocalDate effectiveDate, String note,
                                                  Long userId) {
        return jdbc.sql("""
                        UPDATE standard_version
                           SET reviewer_name = :reviewerName,
                               reviewer_date = :reviewerDate,
                               effective_date = :effectiveDate,
                               published_note = :note,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND effect_status = 'DRAFT'
                           AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("reviewerName", reviewerName)
                .param("reviewerDate", reviewerDate, Types.DATE)
                .param("effectiveDate", effectiveDate, Types.DATE)
                .param("note", note)
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * 绑定源文件并重置解析状态（上传 → NOT_PARSED；提交解析 → QUEUED）：写 source_*、清 parse 错误、version+1。
     * 仅草稿版本可绑定（WHERE effect_status='DRAFT'），返回空表示不存在或非草稿。
     */
    public Optional<VersionRow> bindSource(long id, long sourceFileId, String sourceFileName, String sourceSha256,
                                           Integer sourcePageCount, ParseState parseState, Long userId) {
        return jdbc.sql("""
                        UPDATE standard_version
                           SET source_file_id = :fileId,
                               source_file_name = :fileName,
                               source_sha256 = :sha256,
                               source_page_count = :pageCount,
                               parse_state = :parseState,
                               parse_error_code = NULL,
                               parse_error_message = NULL,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND effect_status = 'DRAFT' AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("fileId", sourceFileId)
                .param("fileName", sourceFileName, Types.VARCHAR)
                .param("sha256", sourceSha256, Types.VARCHAR)
                .param("pageCount", sourcePageCount, Types.INTEGER)
                .param("parseState", parseState.name())
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 解析开始：parse_state='PARSING'（仅草稿版本；返回空表示不存在或已非草稿）。 */
    public Optional<VersionRow> markParsing(long id) {
        return jdbc.sql("""
                        UPDATE standard_version
                           SET parse_state = 'PARSING',
                               updated_at = now()
                         WHERE id = :id AND effect_status = 'DRAFT' AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 解析成功：parse_state='PARSED'、清错误、回写页数（不动 version 乐观锁，解析是后台流程）。 */
    public void markParsed(long id, int pageCount) {
        jdbc.sql("""
                        UPDATE standard_version
                           SET parse_state = 'PARSED',
                               parse_error_code = NULL,
                               parse_error_message = NULL,
                               source_page_count = :pageCount,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("pageCount", pageCount)
                .param("id", id)
                .update();
    }

    /** 解析失败：parse_state='FAILED' + 错误码/原因（原因截断 500 字符，与列宽一致）。 */
    public void markParseFailed(long id, String errorCode, String errorMessage) {
        String truncated = errorMessage == null ? "" : (errorMessage.length() <= 500 ? errorMessage : errorMessage.substring(0, 500));
        jdbc.sql("""
                        UPDATE standard_version
                           SET parse_state = 'FAILED',
                               parse_error_code = :errorCode,
                               parse_error_message = :errorMessage,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        """)
                .param("errorCode", errorCode, Types.VARCHAR)
                .param("errorMessage", truncated, Types.VARCHAR)
                .param("id", id)
                .update();
    }

    /**
     * 新版本发布时把同题录旧的当前版本置为已被替代：effect_status='SUPERSEDED'、is_current=false、
     * superseded_by_version_id=新版本。必须在把新版本置 is_current=true 之前调用（唯一索引约束）。
     *
     * @return 被替代的旧版本 id（0 或 1 个）
     */
    public List<Long> supersedeCurrent(long documentId, long newVersionId, Long userId) {
        return jdbc.sql("""
                        UPDATE standard_version
                           SET effect_status = 'SUPERSEDED',
                               is_current = false,
                               superseded_by_version_id = :newVersionId,
                               updated_at = now(),
                               updated_by = :userId
                         WHERE document_id = :documentId AND id <> :newVersionId
                           AND is_current AND deleted_at IS NULL
                        RETURNING id
                        """)
                .param("newVersionId", newVersionId)
                .param("userId", userId, Types.BIGINT)
                .param("documentId", documentId)
                .query(Long.class)
                .list();
    }

    /** 发布草稿版本：固化 snapshot / 切片计数 / 索引版本并置为生效当前版本（WHERE effect_status='DRAFT'）。 */
    public Optional<VersionRow> publish(long id, String note, Long actorId, int clauseCount, String snapshotJson,
                                        String indexVersion, int chunkCount) {
        return jdbc.sql("""
                        UPDATE standard_version
                           SET effect_status = 'EFFECTIVE',
                               is_current = true,
                               published_at = now(),
                               published_by = :actorId,
                               published_note = :note,
                               published_clause_count = :clauseCount,
                               snapshot = CAST(:snapshot AS jsonb),
                               index_version = :indexVersion,
                               embedding_model_id = NULL,
                               chunk_count = :chunkCount,
                               version = version + 1,
                               updated_by = :actorId,
                               updated_at = now()
                         WHERE id = :id AND effect_status = 'DRAFT' AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("note", note)
                .param("actorId", actorId, Types.BIGINT)
                .param("clauseCount", clauseCount)
                .param("snapshot", snapshotJson)
                .param("indexVersion", indexVersion)
                .param("chunkCount", chunkCount)
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 停用当前生效版本（REPEALED / SUPERSEDED），version+1。 */
    public Optional<VersionRow> deactivate(long id, VersionEffectStatus newStatus, Long supersededByVersionId,
                                           Long actorId) {
        return jdbc.sql("""
                        UPDATE standard_version
                           SET effect_status = :newStatus,
                               is_current = false,
                               superseded_by_version_id = :supersededBy,
                               version = version + 1,
                               updated_by = :actorId,
                               updated_at = now()
                         WHERE id = :id AND effect_status = 'EFFECTIVE' AND is_current AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("newStatus", newStatus.name())
                .param("supersededBy", supersededByVersionId, Types.BIGINT)
                .param("actorId", actorId, Types.BIGINT)
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 重建切片后回写 chunk_count 与 index_version（仅生效中的当前版本）。 */
    public Optional<VersionRow> updateIndex(long id, String indexVersion, int chunkCount) {
        return jdbc.sql("""
                        UPDATE standard_version
                           SET chunk_count = :chunkCount,
                               index_version = :indexVersion,
                               updated_at = now()
                         WHERE id = :id AND effect_status = 'EFFECTIVE' AND is_current AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("chunkCount", chunkCount)
                .param("indexVersion", indexVersion)
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }
}
