package com.sae.audit.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** audit_event 的读写（只追加 + 条件查询；不提供 update/delete）。 */
@Repository
public class AuditEventRepository {

    /** 行记录：detail 保持原始 JSON 文本，由 app 层转 JSON 节点返回。 */
    public record Row(long id, String category, String type, Long actorId, String actorUsername,
                      String targetType, String targetId, String summary, String detailJson,
                      String traceId, OffsetDateTime createdAt) {
    }

    public record InsertCommand(String category, String type, Long actorId, String actorUsername,
                                String targetType, String targetId, String summary, String detailJson,
                                String traceId) {
    }

    public record SearchCriteria(String category, String type, Long actorId, String targetType,
                                 String targetId, OffsetDateTime fromInclusive, OffsetDateTime toExclusive,
                                 int limit, long offset) {
    }

    private static final RowMapper<Row> ROW_MAPPER = (rs, rowNum) -> {
        long actorId = rs.getLong("actor_id");
        Long actor = rs.wasNull() ? null : actorId;
        return new Row(
                rs.getLong("id"),
                rs.getString("event_category"),
                rs.getString("event_type"),
                actor,
                rs.getString("actor_username"),
                rs.getString("target_type"),
                rs.getString("target_id"),
                rs.getString("summary"),
                rs.getString("detail"),
                rs.getString("trace_id"),
                rs.getObject("created_at", OffsetDateTime.class));
    };

    private final JdbcClient jdbc;

    public AuditEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(InsertCommand cmd) {
        jdbc.sql("""
                INSERT INTO audit_event
                    (event_category, event_type, actor_id, actor_username, target_type, target_id,
                     summary, detail, trace_id)
                VALUES (:category, :type, :actorId, :actorUsername, :targetType, :targetId,
                        :summary, CAST(:detail AS jsonb), :traceId)
                """)
                .param("category", cmd.category())
                .param("type", cmd.type())
                .param("actorId", cmd.actorId(), Types.BIGINT)
                .param("actorUsername", cmd.actorUsername(), Types.VARCHAR)
                .param("targetType", cmd.targetType(), Types.VARCHAR)
                .param("targetId", cmd.targetId(), Types.VARCHAR)
                .param("summary", cmd.summary())
                .param("detail", cmd.detailJson(), Types.VARCHAR)
                .param("traceId", cmd.traceId(), Types.VARCHAR)
                .update();
    }

    public List<Row> search(SearchCriteria c) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(c, params);
        params.put("limit", c.limit());
        params.put("offset", c.offset());
        String sql = "SELECT id, event_category, event_type, actor_id, actor_username, target_type, target_id,"
                + " summary, detail::text AS detail, trace_id, created_at"
                + " FROM audit_event" + where
                + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset";
        return jdbc.sql(sql).params(params).query(ROW_MAPPER).list();
    }

    public long count(SearchCriteria c) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(c, params);
        Long total = jdbc.sql("SELECT count(*) FROM audit_event" + where).params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    private static String buildWhere(SearchCriteria c, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<String> conditions = new ArrayList<>();
        if (c.category() != null) {
            conditions.add("event_category = :category");
            params.put("category", c.category());
        }
        if (c.type() != null) {
            conditions.add("event_type = :type");
            params.put("type", c.type());
        }
        if (c.actorId() != null) {
            conditions.add("actor_id = :actorId");
            params.put("actorId", c.actorId());
        }
        if (c.targetType() != null) {
            conditions.add("target_type = :targetType");
            params.put("targetType", c.targetType());
        }
        if (c.targetId() != null) {
            conditions.add("target_id = :targetId");
            params.put("targetId", c.targetId());
        }
        if (c.fromInclusive() != null) {
            conditions.add("created_at >= :fromTs");
            params.put("fromTs", c.fromInclusive());
        }
        if (c.toExclusive() != null) {
            conditions.add("created_at < :toTs");
            params.put("toTs", c.toExclusive());
        }
        conditions.forEach(cond -> where.append(" AND ").append(cond));
        return where.toString();
    }
}
