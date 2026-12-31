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
 * agent_message 读写（全部 SQL 参数化；时间统一转 +08:00 返回）。
 *
 * <p>插入消息与 agent_session.message_count+1 / updated_at 刷新在同一条 CTE SQL 内原子完成。</p>
 */
@Repository
public class AgentMessageRepository {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    /** agent_message 行（时间已转 +08:00）。 */
    public record MessageRow(long id, long sessionId, String role, String content, Long runId,
                             OffsetDateTime createdAt) {
    }

    private static final RowMapper<MessageRow> ROW_MAPPER = (rs, rowNum) -> {
        long runId = rs.getLong("run_id");
        Long run = rs.wasNull() ? null : runId;
        return new MessageRow(
                rs.getLong("id"),
                rs.getLong("session_id"),
                rs.getString("role"),
                rs.getString("content"),
                run,
                toDisplay(rs.getObject("created_at", OffsetDateTime.class)));
    };

    private final JdbcClient jdbc;

    public AgentMessageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 写入一条会话消息并原子刷新会话的 message_count 与 updated_at；返回消息 id。
     *
     * @param role USER / ASSISTANT / SYSTEM
     */
    public long insert(long sessionId, String role, String content, Long runId) {
        Long id = jdbc.sql("""
                WITH ins AS (
                    INSERT INTO agent_message (session_id, role, content, run_id)
                    VALUES (:sessionId, :role, :content, :runId)
                    RETURNING id, session_id
                ), bumped AS (
                    UPDATE agent_session s
                       SET message_count = s.message_count + 1, updated_at = now()
                      FROM ins
                     WHERE s.id = ins.session_id
                    RETURNING s.id
                )
                SELECT ins.id FROM ins
                """)
                .param("sessionId", sessionId)
                .param("role", role)
                .param("content", content)
                .param("runId", runId, Types.BIGINT)
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    /**
     * 会话全部消息（按 id 升序，最多 500 条；演示规模上限保护）。
     */
    public List<MessageRow> listBySession(long sessionId) {
        return jdbc.sql("""
                SELECT id, session_id, role, content, run_id, created_at
                  FROM agent_message
                 WHERE session_id = :sessionId
                 ORDER BY id ASC
                 LIMIT 500
                """)
                .param("sessionId", sessionId)
                .query(ROW_MAPPER)
                .list();
    }

    /**
     * 会话最近 limit 条消息（最终按 id 升序返回，便于直接拼入提示词）。
     */
    public List<MessageRow> listRecentBySession(long sessionId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT id, session_id, role, content, run_id, created_at
                  FROM (
                        SELECT id, session_id, role, content, run_id, created_at
                          FROM agent_message
                         WHERE session_id = :sessionId
                         ORDER BY id DESC
                         LIMIT :limit
                       ) recent
                 ORDER BY id ASC
                """)
                .param("sessionId", sessionId)
                .param("limit", limit)
                .query(ROW_MAPPER)
                .list();
    }

    /** 按 id 读消息。 */
    public Optional<MessageRow> findById(long messageId) {
        return jdbc.sql("""
                SELECT id, session_id, role, content, run_id, created_at
                  FROM agent_message
                 WHERE id = :id
                """)
                .param("id", messageId)
                .query(ROW_MAPPER)
                .optional();
    }

    private static OffsetDateTime toDisplay(OffsetDateTime time) {
        return time == null ? null : time.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
