package com.sae.ai.infra;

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
 * ai_call_log 的数据访问（V8；追加型，无业务外键）。
 *
 * <p>写入统一走 {@link #insert(InsertCommand)}（{@code RETURNING ai_call_id::text}）；
 * request_excerpt / response_excerpt 截断到 2000 字符，error_message 截断到 500 字符；
 * 不存任何 API Key / 请求头。</p>
 */
@Repository
public class AiCallLogRepository {

    private static final int EXCERPT_MAX_CHARS = 2000;
    private static final int MESSAGE_MAX_CHARS = 500;

    /** ai_call_log 一行（created_at 为原始 OffsetDateTime，展示时区由 app 层转换）。 */
    public record Row(
            long id,
            String aiCallId,
            String purpose,
            Long actorId,
            String modelName,
            String promptKey,
            String promptVersion,
            String status,
            String requestHash,
            String requestExcerpt,
            String responseExcerpt,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            int durationMs,
            boolean cacheHit,
            int retryCount,
            String refType,
            String refId,
            String traceId,
            String errorCode,
            String errorMessage,
            OffsetDateTime createdAt) {
    }

    /** 写入命令（可空字段允许 null；空串字段在写库前归一为 ""）。 */
    public record InsertCommand(
            String purpose,
            Long actorId,
            String modelName,
            String promptKey,
            String promptVersion,
            String status,
            String requestHash,
            String requestExcerpt,
            String responseExcerpt,
            int promptTokens,
            int completionTokens,
            int totalTokens,
            int durationMs,
            boolean cacheHit,
            int retryCount,
            String refType,
            String refId,
            String traceId,
            String errorCode,
            String errorMessage) {
    }

    private static final String COLUMNS = "id, ai_call_id::text AS ai_call_id, purpose, actor_id, model_name,"
            + " prompt_key, prompt_version, status, request_hash, request_excerpt, response_excerpt,"
            + " prompt_tokens, completion_tokens, total_tokens, duration_ms, cache_hit, retry_count,"
            + " ref_type, ref_id, trace_id, error_code, error_message, created_at";

    private static final RowMapper<Row> ROW_MAPPER = (rs, rowNum) -> {
        long actorId = rs.getLong("actor_id");
        Long actor = rs.wasNull() ? null : actorId;
        return new Row(
                rs.getLong("id"),
                rs.getString("ai_call_id"),
                rs.getString("purpose"),
                actor,
                rs.getString("model_name"),
                rs.getString("prompt_key"),
                rs.getString("prompt_version"),
                rs.getString("status"),
                rs.getString("request_hash"),
                rs.getString("request_excerpt"),
                rs.getString("response_excerpt"),
                rs.getInt("prompt_tokens"),
                rs.getInt("completion_tokens"),
                rs.getInt("total_tokens"),
                rs.getInt("duration_ms"),
                rs.getBoolean("cache_hit"),
                rs.getInt("retry_count"),
                rs.getString("ref_type"),
                rs.getString("ref_id"),
                rs.getString("trace_id"),
                rs.getString("error_code"),
                rs.getString("error_message"),
                rs.getObject("created_at", OffsetDateTime.class));
    };

    private final JdbcClient jdbc;

    public AiCallLogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 插入一条调用日志，返回数据库生成的 ai_call_id（uuid 字符串）。 */
    public String insert(InsertCommand cmd) {
        return jdbc.sql("""
                        INSERT INTO ai_call_log
                            (purpose, actor_id, model_name, prompt_key, prompt_version, status, request_hash,
                             request_excerpt, response_excerpt, prompt_tokens, completion_tokens, total_tokens,
                             duration_ms, cache_hit, retry_count, ref_type, ref_id, trace_id, error_code, error_message)
                        VALUES
                            (:purpose, :actorId, :modelName, :promptKey, :promptVersion, :status, :requestHash,
                             :requestExcerpt, :responseExcerpt, :promptTokens, :completionTokens, :totalTokens,
                             :durationMs, :cacheHit, :retryCount, :refType, :refId, :traceId, :errorCode, :errorMessage)
                        RETURNING ai_call_id::text
                        """)
                .param("purpose", cmd.purpose())
                .param("actorId", cmd.actorId(), Types.BIGINT)
                .param("modelName", nullToEmpty(cmd.modelName()))
                .param("promptKey", nullToEmpty(cmd.promptKey()))
                .param("promptVersion", nullToEmpty(cmd.promptVersion()))
                .param("status", cmd.status())
                .param("requestHash", cmd.requestHash(), Types.VARCHAR)
                .param("requestExcerpt", truncate(cmd.requestExcerpt(), EXCERPT_MAX_CHARS), Types.VARCHAR)
                .param("responseExcerpt", truncate(cmd.responseExcerpt(), EXCERPT_MAX_CHARS), Types.VARCHAR)
                .param("promptTokens", cmd.promptTokens())
                .param("completionTokens", cmd.completionTokens())
                .param("totalTokens", cmd.totalTokens())
                .param("durationMs", cmd.durationMs())
                .param("cacheHit", cmd.cacheHit())
                .param("retryCount", cmd.retryCount())
                .param("refType", cmd.refType(), Types.VARCHAR)
                .param("refId", cmd.refId(), Types.VARCHAR)
                .param("traceId", cmd.traceId(), Types.VARCHAR)
                .param("errorCode", cmd.errorCode(), Types.VARCHAR)
                .param("errorMessage", truncate(cmd.errorMessage(), MESSAGE_MAX_CHARS), Types.VARCHAR)
                .query(String.class)
                .single();
    }

    /** 按 uuid 字符串查一条（调用方须先校验 uuid 格式，避免 PG 类型转换报错）。 */
    public Optional<Row> findByAiCallId(String aiCallId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM ai_call_log WHERE ai_call_id = CAST(:aiCallId AS uuid)")
                .param("aiCallId", aiCallId)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 条件分页查询（purpose/status/actorId 均可空；按 created_at DESC, id DESC）。 */
    public List<Row> search(String purpose, String status, Long actorId, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(purpose, status, actorId, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM ai_call_log" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(ROW_MAPPER)
                .list();
    }

    /** 与 {@link #search} 同条件的总数。 */
    public long count(String purpose, String status, Long actorId) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(purpose, status, actorId, params);
        Long total = jdbc.sql("SELECT count(*) FROM ai_call_log" + where).params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    private static String buildWhere(String purpose, String status, Long actorId, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (purpose != null && !purpose.isBlank()) {
            where.append(" AND purpose = :purpose");
            params.put("purpose", purpose);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = :status");
            params.put("status", status);
        }
        if (actorId != null) {
            where.append(" AND actor_id = :actorId");
            params.put("actorId", actorId);
        }
        return where.toString();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int maxChars) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }
}
