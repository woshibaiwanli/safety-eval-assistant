package com.sae.project.infra;

import com.sae.project.domain.EnterpriseProfile;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/** enterprise_profile 表的数据访问（jsonb 数组列；乐观锁 version）。 */
@Repository
public class EnterpriseProfileRepository {

    private static final String COLUMNS = "id, company_name, industry, business_types, scale_note, posts,"
            + " equipments, system_elements, remark, version, updated_at";

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final RowMapper<EnterpriseProfile> rowMapper;

    public EnterpriseProfileRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.rowMapper = (rs, rowNum) -> new EnterpriseProfile(
                rs.getLong("id"),
                rs.getString("company_name"),
                rs.getString("industry"),
                JsonLists.fromJson(objectMapper, rs.getString("business_types")),
                rs.getString("scale_note"),
                JsonLists.fromJson(objectMapper, rs.getString("posts")),
                JsonLists.fromJson(objectMapper, rs.getString("equipments")),
                JsonLists.fromJson(objectMapper, rs.getString("system_elements")),
                rs.getString("remark"),
                rs.getInt("version"),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    /** 新建空档案（随项目创建；要素由用户后续在档案页填写）。 */
    public EnterpriseProfile insertEmpty(Long userId) {
        return jdbc.sql("""
                        INSERT INTO enterprise_profile (created_by, updated_by)
                        VALUES (:userId, :userId)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("userId", userId, Types.BIGINT)
                .query(rowMapper)
                .single();
    }

    public Optional<EnterpriseProfile> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM enterprise_profile WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    /** 乐观锁全量保存；返回空表示版本不匹配或记录不存在。 */
    public Optional<EnterpriseProfile> update(long id, int expectedVersion, String companyName, String industry,
                                              List<String> businessTypes, String scaleNote, List<String> posts,
                                              List<String> equipments, List<String> systemElements, String remark,
                                              Long userId) {
        return jdbc.sql("""
                        UPDATE enterprise_profile
                           SET company_name = :companyName,
                               industry = :industry,
                               business_types = CAST(:businessTypes AS jsonb),
                               scale_note = :scaleNote,
                               posts = CAST(:posts AS jsonb),
                               equipments = CAST(:equipments AS jsonb),
                               system_elements = CAST(:systemElements AS jsonb),
                               remark = :remark,
                               version = version + 1,
                               updated_by = :userId,
                               updated_at = now()
                         WHERE id = :id AND version = :expectedVersion AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("companyName", companyName)
                .param("industry", industry)
                .param("businessTypes", JsonLists.toJson(objectMapper, businessTypes))
                .param("scaleNote", scaleNote)
                .param("posts", JsonLists.toJson(objectMapper, posts))
                .param("equipments", JsonLists.toJson(objectMapper, equipments))
                .param("systemElements", JsonLists.toJson(objectMapper, systemElements))
                .param("remark", remark)
                .param("userId", userId, Types.BIGINT)
                .param("id", id)
                .param("expectedVersion", expectedVersion)
                .query(rowMapper)
                .optional();
    }
}
