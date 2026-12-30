package com.sae.project.infra;

import com.sae.project.domain.Project;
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

/** project 表的数据访问（唯一索引 ukp_project_code 兜底编号不重复）。 */
@Repository
public class ProjectRepository {

    private static final String COLUMNS = "id, name, code, industry, scope_note, start_date, end_date,"
            + " enterprise_profile_id, enterprise_profile_version, version, created_at, updated_at";

    private static final RowMapper<Project> ROW_MAPPER = (rs, rowNum) -> new Project(
            rs.getLong("id"),
            rs.getString("name"),
            rs.getString("code"),
            rs.getString("industry"),
            rs.getString("scope_note"),
            rs.getObject("start_date", LocalDate.class),
            rs.getObject("end_date", LocalDate.class),
            rs.getLong("enterprise_profile_id"),
            rs.getInt("enterprise_profile_version"),
            rs.getInt("version"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    public ProjectRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Project> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM project WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    public boolean existsByCode(String code) {
        Long count = jdbc.sql("SELECT count(*) FROM project WHERE code = :code AND deleted_at IS NULL")
                .param("code", code)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    public Project insert(String name, String code, String industry, String scopeNote,
                          LocalDate startDate, LocalDate endDate, long profileId, Long userId) {
        return jdbc.sql("""
                        INSERT INTO project (name, code, industry, scope_note, start_date, end_date,
                                             enterprise_profile_id, enterprise_profile_version, created_by, updated_by)
                        VALUES (:name, :code, :industry, :scopeNote, :startDate, :endDate, :profileId, 0, :userId, :userId)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("name", name)
                .param("code", code)
                .param("industry", industry)
                .param("scopeNote", scopeNote)
                .param("startDate", startDate, Types.DATE)
                .param("endDate", endDate, Types.DATE)
                .param("profileId", profileId)
                .param("userId", userId, Types.BIGINT)
                .query(ROW_MAPPER)
                .single();
    }

    /** 乐观锁更新（WHERE version = :expectedVersion）；返回空表示版本不匹配或记录不存在。 */
    public Optional<Project> update(long id, int expectedVersion, String name, String industry, String scopeNote,
                                    LocalDate startDate, LocalDate endDate, Long userId) {
        return jdbc.sql("""
                        UPDATE project
                           SET name = :name,
                               industry = :industry,
                               scope_note = :scopeNote,
                               start_date = :startDate,
                               end_date = :endDate,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("name", name)
                .param("industry", industry)
                .param("scopeNote", scopeNote)
                .param("startDate", startDate, Types.DATE)
                .param("endDate", endDate, Types.DATE)
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(ROW_MAPPER)
                .optional();
    }

    public void updateProfileVersion(long projectId, int profileVersion) {
        jdbc.sql("UPDATE project SET enterprise_profile_version = :pv WHERE id = :id AND deleted_at IS NULL")
                .param("pv", profileVersion)
                .param("id", projectId)
                .update();
    }

    public List<Project> search(String keyword, String industry, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(keyword, industry, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM project" + where
                        + " ORDER BY updated_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(ROW_MAPPER)
                .list();
    }

    public long count(String keyword, String industry) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(keyword, industry, params);
        Long total = jdbc.sql("SELECT count(*) FROM project" + where).params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    private static String buildWhere(String keyword, String industry, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (name ILIKE :keyword OR code ILIKE :keyword OR scope_note ILIKE :keyword)");
            params.put("keyword", "%" + escapeLike(keyword.trim()) + "%");
        }
        if (industry != null && !industry.isBlank()) {
            where.append(" AND industry = :industry");
            params.put("industry", industry.trim());
        }
        return where.toString();
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
