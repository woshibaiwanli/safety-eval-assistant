package com.sae.auth.infra;

import com.sae.auth.domain.AppUser;
import com.sae.auth.domain.Role;
import com.sae.auth.domain.UserStatus;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** app_user 表的数据访问（参数化 SQL；软删除 deleted_at）。 */
@Repository
public class AppUserRepository {

    private static final String COLUMNS = "id, username, password_hash, display_name, role, status,"
            + " must_change_password, session_epoch, version, password_changed_at, created_at, updated_at";

    private static final RowMapper<AppUser> ROW_MAPPER = (rs, rowNum) -> new AppUser(
            rs.getLong("id"),
            rs.getString("username"),
            rs.getString("password_hash"),
            rs.getString("display_name"),
            Role.valueOf(rs.getString("role")),
            UserStatus.valueOf(rs.getString("status")),
            rs.getBoolean("must_change_password"),
            rs.getInt("session_epoch"),
            rs.getInt("version"),
            rs.getObject("password_changed_at", java.time.OffsetDateTime.class),
            rs.getObject("created_at", java.time.OffsetDateTime.class),
            rs.getObject("updated_at", java.time.OffsetDateTime.class));

    private final JdbcClient jdbc;

    public AppUserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<AppUser> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user WHERE id = :id AND deleted_at IS NULL")
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    public Optional<AppUser> findByUsername(String username) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user WHERE username = :username AND deleted_at IS NULL")
                .param("username", username)
                .query(ROW_MAPPER)
                .optional();
    }

    public boolean existsByUsername(String username) {
        Long count = jdbc.sql("SELECT count(*) FROM app_user WHERE username = :username AND deleted_at IS NULL")
                .param("username", username)
                .query(Long.class)
                .single();
        return count != null && count > 0;
    }

    public long countAll() {
        Long count = jdbc.sql("SELECT count(*) FROM app_user WHERE deleted_at IS NULL").query(Long.class).single();
        return count == null ? 0 : count;
    }

    public AppUser insert(String username, String passwordHash, String displayName, Role role,
                          boolean mustChangePassword) {
        return jdbc.sql("""
                        INSERT INTO app_user (username, password_hash, display_name, role, status,
                                              must_change_password, password_changed_at)
                        VALUES (:username, :passwordHash, :displayName, :role, 'ACTIVE', :mustChange, now())
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("username", username)
                .param("passwordHash", passwordHash)
                .param("displayName", displayName)
                .param("role", role.name())
                .param("mustChange", mustChangePassword)
                .query(ROW_MAPPER)
                .single();
    }

    /** 本人改密：清 must_change_password、刷新 password_changed_at、session_epoch+1；返回更新后的行。 */
    public Optional<AppUser> updateOwnPassword(long id, String passwordHash) {
        return jdbc.sql("""
                        UPDATE app_user
                           SET password_hash = :passwordHash,
                               must_change_password = false,
                               password_changed_at = now(),
                               session_epoch = session_epoch + 1,
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("passwordHash", passwordHash)
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 管理员重置密码：强制下次登录改密、旧会话立即失效（session_epoch+1）。 */
    public Optional<AppUser> resetPasswordByAdmin(long id, String passwordHash) {
        return jdbc.sql("""
                        UPDATE app_user
                           SET password_hash = :passwordHash,
                               must_change_password = true,
                               password_changed_at = now(),
                               session_epoch = session_epoch + 1,
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("passwordHash", passwordHash)
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * 管理员修改资料/角色/状态；角色或状态变化时 session_epoch+1（旧会话立即失效）。
     * 返回空表示用户不存在或已删除。
     */
    public Optional<AppUser> updateAdminFields(long id, String displayName, Role role, UserStatus status,
                                               boolean bumpEpoch) {
        return jdbc.sql("""
                        UPDATE app_user
                           SET display_name = :displayName,
                               role = :role,
                               status = :status,
                               session_epoch = session_epoch + :bumpEpoch,
                               version = version + 1,
                               updated_at = now()
                         WHERE id = :id AND deleted_at IS NULL
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("displayName", displayName)
                .param("role", role.name())
                .param("status", status.name())
                .param("bumpEpoch", bumpEpoch ? 1 : 0)
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    public List<AppUser> search(String keyword, Role role, UserStatus status, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(keyword, role, status, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM app_user" + where
                        + " ORDER BY id ASC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(ROW_MAPPER)
                .list();
    }

    public long count(String keyword, Role role, UserStatus status) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(keyword, role, status, params);
        Long total = jdbc.sql("SELECT count(*) FROM app_user" + where).params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    private static String buildWhere(String keyword, Role role, UserStatus status, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        List<String> conditions = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            conditions.add("(username ILIKE :keyword OR display_name ILIKE :keyword)");
            params.put("keyword", "%" + escapeLike(keyword.trim()) + "%");
        }
        if (role != null) {
            conditions.add("role = :role");
            params.put("role", role.name());
        }
        if (status != null) {
            conditions.add("status = :status");
            params.put("status", status.name());
        }
        conditions.forEach(cond -> where.append(" AND ").append(cond));
        return where.toString();
    }

    /** 转义 LIKE 通配符，避免用户输入的 % / _ 变成通配。 */
    public static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
