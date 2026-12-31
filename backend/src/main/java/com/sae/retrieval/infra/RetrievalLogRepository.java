package com.sae.retrieval.infra;

import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * retrieval_log 表的数据访问（追加型审计：每次检索一行；不改不删）。
 *
 * <p>jsonb 列（expanded_terms / library_ids / filters / result_clause_ids）传 JSON 文本并 CAST；
 * ai_call_id 为 uuid 弱引用（可空），写入时 CAST(:aiCallId AS uuid)。</p>
 */
@Repository
public class RetrievalLogRepository {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public RetrievalLogRepository(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    /** 一条待写入的检索日志（与 V9 retrieval_log 列一一对应）。 */
    public record RetrievalLogRow(
            String query,
            String normalizedQuery,
            List<String> expandedTerms,
            List<Long> libraryIds,
            Map<String, Object> filters,
            Long enterpriseProfileId,
            int topK,
            List<Long> resultClauseIds,
            Double top1Cosine,
            int keywordHitCount,
            Double evidenceScore,
            boolean insufficient,
            String insufficientReason,
            boolean degraded,
            String degradeReason,
            String aiStatus,
            String aiCallId,
            int tookMs,
            Long actorId) {
    }

    /** 插入一条检索日志，返回自增 id（字符串形式由调用方转换）。 */
    public long insert(RetrievalLogRow row) {
        Long id = jdbc.sql("""
                        INSERT INTO retrieval_log
                            (query, normalized_query, expanded_terms, library_ids, filters, enterprise_profile_id,
                             top_k, result_clause_ids, top1_cosine, keyword_hit_count, evidence_score, insufficient,
                             insufficient_reason, degraded, degrade_reason, ai_status, ai_call_id, took_ms, actor_id)
                        VALUES
                            (:query, :normalizedQuery, CAST(:expandedTerms AS jsonb), CAST(:libraryIds AS jsonb),
                             CAST(:filters AS jsonb), :enterpriseProfileId, :topK, CAST(:resultClauseIds AS jsonb),
                             :top1Cosine, :keywordHitCount, :evidenceScore, :insufficient, :insufficientReason,
                             :degraded, :degradeReason, :aiStatus, CAST(:aiCallId AS uuid), :tookMs, :actorId)
                        RETURNING id
                        """)
                .param("query", row.query())
                .param("normalizedQuery", truncate(row.normalizedQuery(), 500))
                .param("expandedTerms", objectMapper.writeValueAsString(
                        row.expandedTerms() == null ? List.of() : row.expandedTerms()))
                .param("libraryIds", objectMapper.writeValueAsString(
                        row.libraryIds() == null ? List.of() : row.libraryIds()))
                .param("filters", objectMapper.writeValueAsString(
                        row.filters() == null ? Map.of() : row.filters()))
                .param("enterpriseProfileId", row.enterpriseProfileId(), Types.BIGINT)
                .param("topK", row.topK())
                .param("resultClauseIds", objectMapper.writeValueAsString(
                        row.resultClauseIds() == null ? List.of() : row.resultClauseIds()))
                .param("top1Cosine", row.top1Cosine(), Types.NUMERIC)
                .param("keywordHitCount", row.keywordHitCount())
                .param("evidenceScore", row.evidenceScore(), Types.NUMERIC)
                .param("insufficient", row.insufficient())
                .param("insufficientReason", row.insufficientReason(), Types.VARCHAR)
                .param("degraded", row.degraded())
                .param("degradeReason", row.degradeReason(), Types.VARCHAR)
                .param("aiStatus", row.aiStatus())
                .param("aiCallId", row.aiCallId(), Types.VARCHAR)
                .param("tookMs", row.tookMs())
                .param("actorId", row.actorId(), Types.BIGINT)
                .query(Long.class)
                .single();
        return id == null ? 0L : id;
    }

    /** 检索日志是否存在（反馈校验 retrievalLogId 用）。 */
    public boolean exists(long id) {
        Boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM retrieval_log WHERE id = :id)")
                .param("id", id)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
