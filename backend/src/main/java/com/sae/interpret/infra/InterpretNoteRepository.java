package com.sae.interpret.infra;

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
 * interpret_note 表的数据访问（JdbcClient + 手写参数化 SQL）：单条 INSERT（自动提交）与查询，
 * 不做业务判定；软删（deleted_at）仅过滤，不提供恢复入口。
 */
@Repository
public class InterpretNoteRepository {

    private static final String COLUMNS =
            "id, project_id, clause_id, standard_version_id, profile_id, profile_version, prompt_version,"
                    + " generic, content, created_by, created_at";
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private final JdbcClient jdbc;
    private final RowMapper<NoteRow> rowMapper;

    public InterpretNoteRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.rowMapper = this::mapRow;
    }

    /** interpret_note 行（createdAt 已转 +08:00）。 */
    public record NoteRow(
            long id,
            Long projectId,
            long clauseId,
            Long standardVersionId,
            Long profileId,
            Integer profileVersion,
            String promptVersion,
            boolean generic,
            String content,
            long createdBy,
            OffsetDateTime createdAt) {
    }

    /** 插入一条笔记，返回自增 id（单条 SQL 自动提交，无需事务）。 */
    public long insert(Long projectId, long clauseId, Long standardVersionId, Long profileId, Integer profileVersion,
                       String promptVersion, boolean generic, String content, long createdBy) {
        Long id = jdbc.sql("""
                        INSERT INTO interpret_note
                            (project_id, clause_id, standard_version_id, profile_id, profile_version,
                             prompt_version, generic, content, created_by)
                        VALUES
                            (:projectId, :clauseId, :standardVersionId, :profileId, :profileVersion,
                             :promptVersion, :generic, :content, :createdBy)
                        RETURNING id
                        """)
                .param("projectId", projectId, Types.BIGINT)
                .param("clauseId", clauseId)
                .param("standardVersionId", standardVersionId, Types.BIGINT)
                .param("profileId", profileId, Types.BIGINT)
                .param("profileVersion", profileVersion, Types.INTEGER)
                .param("promptVersion", promptVersion == null || promptVersion.isBlank() ? null : promptVersion,
                        Types.VARCHAR)
                .param("generic", generic)
                .param("content", content)
                .param("createdBy", createdBy)
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    /** 分页查询（projectId/clauseId/createdBy 均可选过滤）；按 created_at DESC, id DESC。 */
    public List<NoteRow> search(Long projectIdOrNull, Long clauseIdOrNull, Long createdByOrNull,
                                int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(projectIdOrNull, clauseIdOrNull, createdByOrNull, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM interpret_note" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(rowMapper)
                .list();
    }

    public long count(Long projectIdOrNull, Long clauseIdOrNull, Long createdByOrNull) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(projectIdOrNull, clauseIdOrNull, createdByOrNull, params);
        Long total = jdbc.sql("SELECT count(*) FROM interpret_note" + where)
                .params(params)
                .query(Long.class)
                .single();
        return total == null ? 0L : total;
    }

    /** 按 id 查单条（未删除的）；不存在返回空。 */
    public Optional<NoteRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM interpret_note WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    private static String buildWhere(Long projectIdOrNull, Long clauseIdOrNull, Long createdByOrNull,
                                     Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        if (projectIdOrNull != null) {
            where.append(" AND project_id = :projectId");
            params.put("projectId", projectIdOrNull);
        }
        if (clauseIdOrNull != null) {
            where.append(" AND clause_id = :clauseId");
            params.put("clauseId", clauseIdOrNull);
        }
        if (createdByOrNull != null) {
            where.append(" AND created_by = :createdBy");
            params.put("createdBy", createdByOrNull);
        }
        return where.toString();
    }

    private NoteRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long projectId = rs.getLong("project_id");
        Long project = rs.wasNull() ? null : projectId;
        long standardVersionId = rs.getLong("standard_version_id");
        Long versionId = rs.wasNull() ? null : standardVersionId;
        long profileId = rs.getLong("profile_id");
        Long profile = rs.wasNull() ? null : profileId;
        int profileVersion = rs.getInt("profile_version");
        Integer version = rs.wasNull() ? null : profileVersion;
        OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
        return new NoteRow(
                rs.getLong("id"),
                project,
                rs.getLong("clause_id"),
                versionId,
                profile,
                version,
                rs.getString("prompt_version"),
                rs.getBoolean("generic"),
                rs.getString("content"),
                rs.getLong("created_by"),
                createdAt == null ? null : createdAt.withOffsetSameInstant(DISPLAY_OFFSET));
    }
}
