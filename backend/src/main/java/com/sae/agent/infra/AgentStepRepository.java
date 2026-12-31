package com.sae.agent.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * agent_step 读写（ReAct 执行轨迹；JSONB 通过 CAST(:x AS jsonb) 写入、::text 读出；全部 SQL 参数化）。
 */
@Repository
public class AgentStepRepository {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    /** 待写入的一步（JSON 字段为合法 JSON 文本或 null）。 */
    public record NewStep(long runId, int seq, String thought, String action, String toolName,
                          String toolArgumentsJson, String toolResultJson, Boolean toolSuccess,
                          String observationSummary, int durationMs, String errorMessage) {
    }

    /** agent_step 行（toolArguments / toolResult 为原始 JSON 文本，由应用层解析为 JSON 节点）。 */
    public record StepRow(long id, long runId, int seq, String thought, String action, String toolName,
                          String toolArgumentsJson, String toolResultJson, Boolean toolSuccess,
                          String observationSummary, int durationMs, String errorMessage,
                          OffsetDateTime createdAt) {
    }

    private static final RowMapper<StepRow> ROW_MAPPER = (rs, rowNum) -> {
        boolean success = rs.getBoolean("tool_success");
        Boolean toolSuccess = rs.wasNull() ? null : success;
        return new StepRow(
                rs.getLong("id"),
                rs.getLong("run_id"),
                rs.getInt("seq"),
                rs.getString("thought"),
                rs.getString("action"),
                rs.getString("tool_name"),
                rs.getString("tool_arguments"),
                rs.getString("tool_result"),
                toolSuccess,
                rs.getString("observation_summary"),
                rs.getInt("duration_ms"),
                rs.getString("error_message"),
                toDisplay(rs.getObject("created_at", OffsetDateTime.class)));
    };

    private final JdbcClient jdbc;

    public AgentStepRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 追加一步（每步一条 INSERT 独立持久化，运行过程可观测）。 */
    public void insert(NewStep step) {
        jdbc.sql("""
                INSERT INTO agent_step
                    (run_id, seq, thought, action, tool_name, tool_arguments, tool_result, tool_success,
                     observation_summary, duration_ms, error_message)
                VALUES (:runId, :seq, :thought, :action, :toolName, CAST(:toolArguments AS jsonb),
                        CAST(:toolResult AS jsonb), :toolSuccess, :observationSummary, :durationMs, :errorMessage)
                """)
                .param("runId", step.runId())
                .param("seq", step.seq())
                .param("thought", step.thought(), Types.VARCHAR)
                .param("action", step.action())
                .param("toolName", step.toolName(), Types.VARCHAR)
                .param("toolArguments", step.toolArgumentsJson(), Types.VARCHAR)
                .param("toolResult", step.toolResultJson(), Types.VARCHAR)
                .param("toolSuccess", step.toolSuccess(), Types.BOOLEAN)
                .param("observationSummary", step.observationSummary(), Types.VARCHAR)
                .param("durationMs", Math.max(0, step.durationMs()))
                .param("errorMessage", clip(step.errorMessage(), 500), Types.VARCHAR)
                .update();
    }

    /** 某个运行的全部步骤（seq 升序）。 */
    public List<StepRow> listByRun(long runId) {
        return jdbc.sql("""
                SELECT id, run_id, seq, thought, action, tool_name, tool_arguments::text AS tool_arguments,
                       tool_result::text AS tool_result, tool_success, observation_summary, duration_ms,
                       error_message, created_at
                  FROM agent_step
                 WHERE run_id = :runId
                 ORDER BY seq ASC, id ASC
                """)
                .param("runId", runId)
                .query(ROW_MAPPER)
                .list();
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
