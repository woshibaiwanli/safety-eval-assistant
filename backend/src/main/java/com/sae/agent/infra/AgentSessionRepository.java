package com.sae.agent.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * agent_session 读写（全部 SQL 参数化；时间统一转 +08:00 返回）。
 *
 * <p>message_count 由 {@link AgentMessageRepository#insert} 随消息插入原子 +1；
 * {@link #touch(long, String)} 只刷新 model_id / updated_at，避免重复计数。</p>
 */
@Repository
public class AgentSessionRepository {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    /** agent_session 行（时间已转 +08:00）。 */
    public record SessionRow(long id, String title, Long projectId, long createdBy, String modelId,
                             int messageCount, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    private static final RowMapper<SessionRow> ROW_MAPPER = (rs, rowNum) -> {
        long projectId = rs.getLong("project_id");
        Long project = rs.wasNull() ? null : projectId;
        return new SessionRow(
                rs.getLong("id"),
                rs.getString("title"),
                project,
                rs.getLong("created_by"),
                rs.getString("model_id"),
                rs.getInt("message_count"),
                toDisplay(rs.getObject("created_at", OffsetDateTime.class)),
                toDisplay(rs.getObject("updated_at", OffsetDateTime.class)));
    };

    private final JdbcClient jdbc;

    public AgentSessionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 新建会话（message_count=0），返回自增 id。 */
    public long insert(String title, Long projectId, long createdBy) {
        Long id = jdbc.sql("""
                INSERT INTO agent_session (title, project_id, created_by)
                VALUES (:title, :projectId, :createdBy)
                RETURNING id
                """)
                .param("title", title)
                .param("projectId", projectId, Types.BIGINT)
                .param("createdBy", createdBy)
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    /** 按 id 读会话（软删过滤）。 */
    public Optional<SessionRow> findById(long sessionId) {
        return jdbc.sql("""
                SELECT id, title, project_id, created_by, model_id, message_count, created_at, updated_at
                  FROM agent_session
                 WHERE id = :id AND deleted_at IS NULL
                """)
                .param("id", sessionId)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 会话分页列表（updated_at desc, id desc）；ownerId 为 null 表示全部（仅 ADMIN）。 */
    public List<SessionRow> listByOwner(Long ownerId, int limit, long offset) {
        if (ownerId == null) {
            return jdbc.sql("""
                    SELECT id, title, project_id, created_by, model_id, message_count, created_at, updated_at
                      FROM agent_session
                     WHERE deleted_at IS NULL
                     ORDER BY updated_at DESC, id DESC
                     LIMIT :limit OFFSET :offset
                    """)
                    .param("limit", limit)
                    .param("offset", offset)
                    .query(ROW_MAPPER)
                    .list();
        }
        return jdbc.sql("""
                SELECT id, title, project_id, created_by, model_id, message_count, created_at, updated_at
                  FROM agent_session
                 WHERE deleted_at IS NULL AND created_by = :ownerId
                 ORDER BY updated_at DESC, id DESC
                 LIMIT :limit OFFSET :offset
                """)
                .param("ownerId", ownerId)
                .param("limit", limit)
                .param("offset", offset)
                .query(ROW_MAPPER)
                .list();
    }

    /** 会话总数（ownerId 为 null 表示全部）。 */
    public long countByOwner(Long ownerId) {
        Long total;
        if (ownerId == null) {
            total = jdbc.sql("SELECT count(*) FROM agent_session WHERE deleted_at IS NULL")
                    .query(Long.class).single();
        } else {
            total = jdbc.sql("SELECT count(*) FROM agent_session WHERE deleted_at IS NULL AND created_by = :ownerId")
                    .param("ownerId", ownerId)
                    .query(Long.class).single();
        }
        return total == null ? 0L : total;
    }

    /** 刷新会话的模型与更新时间（modelId 为 null 时保留原值；不改变 message_count）。 */
    public void touch(long sessionId, String modelId) {
        jdbc.sql("""
                UPDATE agent_session
                   SET model_id = COALESCE(:modelId, model_id), updated_at = now()
                 WHERE id = :id AND deleted_at IS NULL
                """)
                .param("modelId", modelId, Types.VARCHAR)
                .param("id", sessionId)
                .update();
    }

    /** 更新会话绑定的项目（Message 携带 projectId 时使用）。 */
    public void updateProjectId(long sessionId, long projectId) {
        jdbc.sql("""
                UPDATE agent_session
                   SET project_id = :projectId, updated_at = now()
                 WHERE id = :id AND deleted_at IS NULL
                """)
                .param("projectId", projectId)
                .param("id", sessionId)
                .update();
    }

    private static OffsetDateTime toDisplay(OffsetDateTime time) {
        return time == null ? null : time.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
