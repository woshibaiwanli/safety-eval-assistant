package com.sae.agent.infra;

import com.sae.agent.domain.AgentRunState;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * agent_run 读写（运行状态持久化；全部 SQL 参数化；时间统一转 +08:00 返回）。
 *
 * <p>状态流转全部用带条件的 UPDATE（markRunning 仅 PENDING 可置 RUNNING；finish 仅 PENDING/RUNNING 可写终态），
 * 保证并发/重复执行时不会覆盖终态。</p>
 */
@Repository
public class AgentRunRepository {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);
    /** error_message 列为 varchar(500)：写入前截断。 */
    private static final int ERROR_MESSAGE_MAX = 500;

    /** agent_run 行（时间已转 +08:00）。 */
    public record RunRow(long id, long sessionId, AgentRunState state, Long inputMessageId, Long answerMessageId,
                         String finalAnswer, String errorCode, String errorMessage, String modelId,
                         String promptVersion, int stepCount, int totalTokens, boolean cancelRequested,
                         OffsetDateTime startedAt, OffsetDateTime finishedAt, long createdBy,
                         OffsetDateTime createdAt) {
    }

    private static final RowMapper<RunRow> ROW_MAPPER = (rs, rowNum) -> new RunRow(
            rs.getLong("id"),
            rs.getLong("session_id"),
            AgentRunState.valueOf(rs.getString("state")),
            nullableLong(rs, "input_message_id"),
            nullableLong(rs, "answer_message_id"),
            rs.getString("final_answer"),
            rs.getString("error_code"),
            rs.getString("error_message"),
            rs.getString("model_id"),
            rs.getString("prompt_version"),
            rs.getInt("step_count"),
            rs.getInt("total_tokens"),
            rs.getBoolean("cancel_requested"),
            toDisplay(rs.getObject("started_at", OffsetDateTime.class)),
            toDisplay(rs.getObject("finished_at", OffsetDateTime.class)),
            rs.getLong("created_by"),
            toDisplay(rs.getObject("created_at", OffsetDateTime.class)));

    private static final String COLUMNS = """
            id, session_id, state, input_message_id, answer_message_id, final_answer, error_code,
            error_message, model_id, prompt_version, step_count, total_tokens, cancel_requested,
            started_at, finished_at, created_by, created_at""";

    private final JdbcClient jdbc;

    public AgentRunRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 创建 PENDING 运行，返回自增 id。 */
    public long insert(long sessionId, long inputMessageId, long createdBy) {
        Long id = jdbc.sql("""
                INSERT INTO agent_run (session_id, state, input_message_id, created_by)
                VALUES (:sessionId, 'PENDING', :inputMessageId, :createdBy)
                RETURNING id
                """)
                .param("sessionId", sessionId)
                .param("inputMessageId", inputMessageId)
                .param("createdBy", createdBy)
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    /** 按 id 读运行。 */
    public Optional<RunRow> findById(long runId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM agent_run WHERE id = :id")
                .param("id", runId)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 会话最近 limit 条运行（id 倒序）。 */
    public List<RunRow> listBySession(long sessionId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return jdbc.sql("SELECT " + COLUMNS + " FROM agent_run WHERE session_id = :sessionId"
                        + " ORDER BY id DESC LIMIT :limit")
                .param("sessionId", sessionId)
                .param("limit", limit)
                .query(ROW_MAPPER)
                .list();
    }

    /**
     * PENDING → RUNNING（写入模型与提示词版本、开始时间）。
     *
     * @return true 表示本次调用成功接管执行；false 表示运行已不在 PENDING（被其它线程/取消/重复提交）
     */
    public boolean markRunning(long runId, String modelId, String promptVersion) {
        int updated = jdbc.sql("""
                UPDATE agent_run
                   SET state = 'RUNNING', model_id = :modelId, prompt_version = :promptVersion, started_at = now()
                 WHERE id = :id AND state = 'PENDING'
                """)
                .param("modelId", modelId, Types.VARCHAR)
                .param("promptVersion", promptVersion, Types.VARCHAR)
                .param("id", runId)
                .update();
        return updated > 0;
    }

    /**
     * 写入终态（仅 PENDING/RUNNING 可写；终态不可覆盖）。
     */
    public void finish(long runId, AgentRunState state, String finalAnswer, String errorCode, String errorMessage,
                       int stepCount, int totalTokens, Long answerMessageId) {
        jdbc.sql("""
                UPDATE agent_run
                   SET state = :state,
                       final_answer = :finalAnswer,
                       error_code = :errorCode,
                       error_message = :errorMessage,
                       step_count = :stepCount,
                       total_tokens = :totalTokens,
                       answer_message_id = COALESCE(:answerMessageId, answer_message_id),
                       finished_at = now()
                 WHERE id = :id AND state IN ('PENDING', 'RUNNING')
                """)
                .param("state", state.name())
                .param("finalAnswer", finalAnswer, Types.VARCHAR)
                .param("errorCode", clip(errorCode, 64), Types.VARCHAR)
                .param("errorMessage", clip(errorMessage, ERROR_MESSAGE_MAX), Types.VARCHAR)
                .param("stepCount", stepCount)
                .param("totalTokens", totalTokens)
                .param("answerMessageId", answerMessageId, Types.BIGINT)
                .param("id", runId)
                .update();
    }

    /**
     * 请求取消（仅 PENDING/RUNNING 可置 cancel_requested=true）；返回受影响行数（0 表示已终态/不存在）。
     */
    public int requestCancel(long runId) {
        return jdbc.sql("""
                UPDATE agent_run
                   SET cancel_requested = TRUE
                 WHERE id = :id AND state IN ('PENDING', 'RUNNING')
                """)
                .param("id", runId)
                .update();
    }

    /** 是否已请求取消（运行不存在返回 false）。 */
    public boolean isCancelRequested(long runId) {
        return jdbc.sql("SELECT cancel_requested FROM agent_run WHERE id = :id")
                .param("id", runId)
                .query(Boolean.class)
                .optional()
                .orElse(Boolean.FALSE);
    }

    /** 回填产出 assistant 消息的 id。 */
    public int linkAnswerMessage(long runId, long messageId) {
        return jdbc.sql("UPDATE agent_run SET answer_message_id = :messageId WHERE id = :id")
                .param("messageId", messageId)
                .param("id", runId)
                .update();
    }

    /**
     * 启动恢复：把服务重启前遗留的 PENDING/RUNNING 运行统一标记为 FAILED（SAE-AGENT-4004）。
     *
     * @return 被标记的条数
     */
    public int recoverInterrupted() {
        return jdbc.sql("""
                UPDATE agent_run
                   SET state = 'FAILED',
                       error_code = 'SAE-AGENT-4004',
                       error_message = '服务重启导致执行中断，请重新发起',
                       finished_at = now()
                 WHERE state IN ('PENDING', 'RUNNING')
                """)
                .update();
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static OffsetDateTime toDisplay(OffsetDateTime time) {
        return time == null ? null : time.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
