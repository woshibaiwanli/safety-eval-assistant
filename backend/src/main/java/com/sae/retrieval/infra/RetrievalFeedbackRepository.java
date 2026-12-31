package com.sae.retrieval.infra;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * retrieval_feedback 表的数据访问：只写入（PENDING）与查询（按创建人/状态过滤），不改条款表、不改当次检索结果。
 */
@Repository
public class RetrievalFeedbackRepository {

    private static final String COLUMNS =
            "id, retrieval_log_id, clause_id, reason, note, state, created_by, created_at, handled_at";
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private final JdbcClient jdbc;
    private final RowMapper<FeedbackRow> rowMapper;

    public RetrievalFeedbackRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
        this.rowMapper = this::mapRow;
    }

    /** retrieval_feedback 行（createdAt/handledAt 已转 +08:00）。 */
    public record FeedbackRow(
            long id,
            Long retrievalLogId,
            long clauseId,
            String reason,
            String note,
            String state,
            Long createdBy,
            OffsetDateTime createdAt,
            OffsetDateTime handledAt) {
    }

    /** 插入一条 PENDING 反馈，返回自增 id。 */
    public long insert(Long retrievalLogId, long clauseId, String reason, String note, long createdBy) {
        Long id = jdbc.sql("""
                        INSERT INTO retrieval_feedback (retrieval_log_id, clause_id, reason, note, state, created_by)
                        VALUES (:retrievalLogId, :clauseId, :reason, :note, 'PENDING', :createdBy)
                        RETURNING id
                        """)
                .param("retrievalLogId", retrievalLogId, Types.BIGINT)
                .param("clauseId", clauseId)
                .param("reason", reason)
                .param("note", note == null ? "" : note)
                .param("createdBy", createdBy)
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    /** 分页查询（createdBy 非空 = 只看该用户；state 非空 = 按状态过滤）；按 created_at DESC, id DESC。 */
    public List<FeedbackRow> search(Long createdByOrNull, String stateOrNull, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(createdByOrNull, stateOrNull, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM retrieval_feedback" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(rowMapper)
                .list();
    }

    public long count(Long createdByOrNull, String stateOrNull) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(createdByOrNull, stateOrNull, params);
        Long total = jdbc.sql("SELECT count(*) FROM retrieval_feedback" + where)
                .params(params)
                .query(Long.class)
                .single();
        return total == null ? 0L : total;
    }

    private static String buildWhere(Long createdByOrNull, String stateOrNull, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        if (createdByOrNull != null) {
            where.append(" AND created_by = :createdBy");
            params.put("createdBy", createdByOrNull);
        }
        if (stateOrNull != null && !stateOrNull.isBlank()) {
            where.append(" AND state = :state");
            params.put("state", stateOrNull.trim());
        }
        return where.toString();
    }

    private FeedbackRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long retrievalLogId = rs.getLong("retrieval_log_id");
        Long logId = rs.wasNull() ? null : retrievalLogId;
        long createdBy = rs.getLong("created_by");
        Long creator = rs.wasNull() ? null : createdBy;
        OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
        OffsetDateTime handledAt = rs.getObject("handled_at", OffsetDateTime.class);
        return new FeedbackRow(
                rs.getLong("id"),
                logId,
                rs.getLong("clause_id"),
                rs.getString("reason"),
                rs.getString("note"),
                rs.getString("state"),
                creator,
                createdAt == null ? null : createdAt.withOffsetSameInstant(DISPLAY_OFFSET),
                handledAt == null ? null : handledAt.withOffsetSameInstant(DISPLAY_OFFSET));
    }
}
