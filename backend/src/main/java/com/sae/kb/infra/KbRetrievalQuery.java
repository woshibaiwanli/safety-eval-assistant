package com.sae.kb.infra;

import com.sae.kb.api.ChunkHit;
import com.sae.kb.api.KbAnchor;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.kb.api.KbRetrievalPort.ChunkToEmbed;
import com.sae.kb.api.KbRetrievalPort.IndexableVersion;
import com.sae.kb.api.ScopeStats;
import com.sae.kb.api.SearchFilter;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * 检索/索引端口的数据访问（kb.infra，JdbcClient + 手写参数化 SQL）：只读查询 + 向量写入（saveVersionEmbeddings）。
 *
 * <p>基础过滤（契约 §3.1，别名 chunk=c、条款=k、版本=v、题录=d）：</p>
 * <ul>
 *   <li>默认（includeHistory=false）：{@code v.is_current AND v.effect_status='EFFECTIVE' AND c.effect_status='EFFECTIVE'
 *       AND v.published_at IS NOT NULL}（草稿/未发布内容永不可检索）；</li>
 *   <li>includeHistory=true：{@code EFFECTIVE/REPEALED/SUPERSEDED} 且已发布；</li>
 *   <li>includeCustomUnverified=false：排除 {@code v.is_custom_unverified}；libraryIds/industryCode/domainTag/mandatoryOnly
 *       按契约拼接。</li>
 * </ul>
 *
 * <p>关键词通道：对每个 term 做 {@code content/title/clause_no ILIKE '%term%'}（OR），normalizedQuery 非空时追加
 * {@code clause_no ILIKE '%norm%'}；粗排分 = 条款号精确/前缀/包含加分 + 内容或标题包含整句加分 + {@code similarity(content, normQ)}；
 * 返回值写入 {@link ChunkHit#keywordScore()}（即该粗排分，cosine 为 null）。</p>
 *
 * <p>向量通道：{@code 1 - (embedding <=> CAST(:vec AS vector))} 作为 cosine，仅查 {@code is_active AND embedding_model_id=:modelId}，
 * 按距离升序；返回值写入 {@link ChunkHit#cosine()}（keywordScore 为 null）。向量字面量固定 6 位小数（Locale.ROOT），维数必须为 1024。</p>
 */
@Repository
public class KbRetrievalQuery {

    /** 向量维数（与 kb_chunk_embedding.embedding vector(1024) 一致）。 */
    public static final int EMBEDDING_DIM = 1024;

    private static final String HIT_COLUMNS = """
            c.id AS chunk_id, c.clause_id, c.standard_version_id, d.id AS document_id, d.standard_no,
            d.name AS standard_name, v.version_label, k.clause_no, k.title AS clause_title, k.clause_level,
            k.mandatory, k.industry_code, c.domain_tags::text AS domain_tags, c.content, k.text_content,
            k.anchors::text AS anchors, v.effect_status, v.is_custom_unverified
            """;

    private static final String JOINS = """
            JOIN kb_clause k ON k.id = c.clause_id AND k.deleted_at IS NULL
            JOIN standard_version v ON v.id = c.standard_version_id AND v.deleted_at IS NULL
            JOIN standard_document d ON d.id = v.document_id AND d.deleted_at IS NULL
            """;

    private final JdbcClient jdbc;
    private final KbJson kbJson;
    private final ObjectMapper objectMapper;

    public KbRetrievalQuery(JdbcClient jdbc, KbJson kbJson, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.kbJson = kbJson;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 关键词通道

    public List<ChunkHit> keywordCandidates(List<String> terms, String normalizedQuery, SearchFilter filter, int limit) {
        String norm = normalizedQuery == null ? "" : normalizedQuery.trim();
        List<String> cleanTerms = terms == null ? List.of() : terms.stream()
                .filter(t -> t != null && !t.isBlank()).map(String::trim).distinct().toList();
        if (cleanTerms.isEmpty() && norm.isEmpty()) {
            return List.of();
        }
        FilterSql fs = filterSql(filter);
        Map<String, Object> params = new LinkedHashMap<>(fs.params());

        // 匹配条件：每个 term 一组 OR（content/title/clause_no ILIKE）；整句非空时追加 clause_no ILIKE '%整句%'
        StringBuilder match = new StringBuilder();
        if (!cleanTerms.isEmpty()) {
            match.append(" AND (");
            for (int i = 0; i < cleanTerms.size(); i++) {
                if (i > 0) {
                    match.append(" OR ");
                }
                String name = "t" + i;
                match.append("(c.content ILIKE :").append(name).append(" OR k.title ILIKE :").append(name)
                        .append(" OR k.clause_no ILIKE :").append(name).append(")");
                params.put(name, "%" + escapeLike(cleanTerms.get(i)) + "%");
            }
            if (!norm.isEmpty()) {
                match.append(" OR k.clause_no ILIKE :qLike");
                params.put("qLike", "%" + escapeLike(norm) + "%");
            }
            match.append(")");
        } else {
            match.append(" AND k.clause_no ILIKE :qLike");
            params.put("qLike", "%" + escapeLike(norm) + "%");
        }

        // 粗排表达式（越大越好）：条款号命中 100/50 + 整句包含 10 + 命中的查询词个数 + 内容 trigram 相似度（仅作同分次序）
        // 说明：仅用 trigram similarity 会让短条款靠前（长条款即使命中多个关键词也排后），
        // 因此以“命中查询词个数”为主信号（每个 term 最多计 1 分），相似度只在同一命中数内做次序。
        String scoreExpr;
        if (!norm.isEmpty()) {
            params.put("normQ", norm);
            params.put("normPrefix", escapeLike(norm) + "%");
            StringBuilder expr = new StringBuilder();
            expr.append("((CASE WHEN lower(k.clause_no) = :normQ THEN 100 WHEN k.clause_no ILIKE :normPrefix THEN 50");
            String clauseToken = firstClauseNoToken(cleanTerms);
            if (clauseToken != null) {
                // 查询里带条款号 token（如 syn-lxfd-04-001）时，命中该条款号的候选与“前缀命中”同档加分
                expr.append(" WHEN k.clause_no ILIKE :clauseToken THEN 50");
                params.put("clauseToken", "%" + escapeLike(clauseToken) + "%");
            }
            expr.append(" ELSE 0 END) + (CASE WHEN c.content ILIKE :qLike OR k.title ILIKE :qLike THEN 10 ELSE 0 END)");
            if (!cleanTerms.isEmpty()) {
                expr.append(" + (");
                for (int i = 0; i < cleanTerms.size(); i++) {
                    if (i > 0) {
                        expr.append(" + ");
                    }
                    expr.append("(CASE WHEN c.content ILIKE :t").append(i).append(" OR k.title ILIKE :t").append(i)
                            .append(" OR k.clause_no ILIKE :t").append(i).append(" THEN 1 ELSE 0 END)");
                }
                expr.append(")");
            }
            expr.append(" + similarity(c.content, :normQ))");
            scoreExpr = expr.toString();
        } else {
            scoreExpr = "0.0";
        }

        String sql = "SELECT " + HIT_COLUMNS + ", " + scoreExpr + " AS rank_score, NULL::double precision AS cosine"
                + " FROM kb_chunk c " + JOINS + " WHERE c.deleted_at IS NULL" + fs.sql() + match
                + " ORDER BY rank_score DESC, c.id ASC LIMIT :limit";
        params.put("limit", limit);
        return jdbc.sql(sql).params(params).query(this::mapHit).list();
    }

    // ------------------------------------------------------------------ 向量通道

    public List<ChunkHit> vectorNeighbors(String modelId, float[] queryVector, SearchFilter filter, int limit) {
        if (modelId == null || modelId.isBlank() || queryVector == null) {
            return List.of();
        }
        String vectorLiteral = toVectorLiteral(queryVector);
        FilterSql fs = filterSql(filter);
        Map<String, Object> params = new LinkedHashMap<>(fs.params());
        params.put("modelId", modelId);
        params.put("vec", vectorLiteral);
        params.put("limit", limit);
        String sql = "SELECT " + HIT_COLUMNS + ", NULL::double precision AS rank_score,"
                + " 1 - (e.embedding <=> CAST(:vec AS vector)) AS cosine"
                + " FROM kb_chunk_embedding e JOIN kb_chunk c ON c.id = e.chunk_id " + JOINS
                + " WHERE c.deleted_at IS NULL AND e.is_active = true AND e.embedding_model_id = :modelId"
                + fs.sql()
                + " ORDER BY e.embedding <=> CAST(:vec AS vector) ASC, c.id ASC LIMIT :limit";
        return jdbc.sql(sql).params(params).query(this::mapHit).list();
    }

    // ------------------------------------------------------------------ 统计 / 存在性

    public ScopeStats scopeStats(SearchFilter filter, String modelId) {
        FilterSql fs = filterSql(filter);
        Map<String, Object> params = new LinkedHashMap<>(fs.params());
        String indexedExpr;
        if (modelId == null || modelId.isBlank()) {
            indexedExpr = "EXISTS (SELECT 1 FROM kb_chunk_embedding e WHERE e.chunk_id = c.id AND e.is_active)";
        } else {
            indexedExpr = "EXISTS (SELECT 1 FROM kb_chunk_embedding e WHERE e.chunk_id = c.id AND e.is_active"
                    + " AND e.embedding_model_id = :modelId)";
            params.put("modelId", modelId);
        }
        String sql = "SELECT count(DISTINCT d.id) AS documents, count(DISTINCT v.id) AS versions,"
                + " count(c.id) AS chunks, count(DISTINCT c.clause_id) AS clauses,"
                + " count(c.id) FILTER (WHERE " + indexedExpr + ") AS indexed_chunks"
                + " FROM kb_chunk c " + JOINS + " WHERE c.deleted_at IS NULL" + fs.sql();
        return jdbc.sql(sql).params(params).query((rs, rowNum) -> new ScopeStats(
                rs.getInt("documents"), rs.getInt("versions"), rs.getInt("clauses"),
                rs.getInt("chunks"), rs.getInt("indexed_chunks"))).single();
    }

    public boolean clauseExists(long clauseId) {
        Boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM kb_clause WHERE id = :id AND deleted_at IS NULL)")
                .param("id", clauseId)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    /**
     * 取单条“可解读”的条款（F2 条款解读用）：当前现行版本且已发布、文档未删除；不满足 → null。
     * effectiveDate 取 v.effective_date::text（yyyy-MM-dd）。
     */
    public KbRetrievalPort.InterpretableClause clauseForInterpret(long clauseId) {
        return jdbc.sql("""
                        SELECT k.id AS clause_id, k.clause_no, k.title AS clause_title, k.clause_level,
                               k.mandatory, k.text_content, k.anchors::text AS anchors,
                               v.id AS standard_version_id, v.version_label, v.effect_status, v.is_custom_unverified,
                               v.published_at, v.effective_date::text AS effective_date,
                               d.id AS document_id, d.standard_no, d.name AS standard_name
                          FROM kb_clause k
                          JOIN standard_version v ON v.id = k.standard_version_id AND v.is_current = true
                               AND v.published_at IS NOT NULL AND v.deleted_at IS NULL
                          JOIN standard_document d ON d.id = v.document_id AND d.deleted_at IS NULL
                         WHERE k.id = :id AND k.deleted_at IS NULL
                        """)
                .param("id", clauseId)
                .query((rs, rowNum) -> {
                    List<KbAnchor> anchors = kbJson.fromJsonAnchors(rs.getString("anchors")).stream()
                            .map(a -> new KbAnchor(a.page(), a.charStart(), a.charEnd(), a.clauseNoPath(), a.fileId()))
                            .toList();
                    java.time.OffsetDateTime publishedAt = rs.getObject("published_at", java.time.OffsetDateTime.class);
                    return new KbRetrievalPort.InterpretableClause(
                            rs.getLong("clause_id"),
                            rs.getString("clause_no"),
                            rs.getString("clause_title"),
                            rs.getShort("clause_level"),
                            rs.getString("mandatory"),
                            rs.getString("text_content"),
                            anchors,
                            rs.getLong("standard_version_id"),
                            rs.getString("version_label"),
                            rs.getString("standard_no"),
                            rs.getString("standard_name"),
                            rs.getString("effect_status"),
                            rs.getBoolean("is_custom_unverified"),
                            publishedAt,
                            rs.getString("effective_date"),
                            rs.getLong("document_id"));
                })
                .optional()
                .orElse(null);
    }

    public boolean versionExists(long versionId) {
        Boolean exists = jdbc.sql(
                        "SELECT EXISTS (SELECT 1 FROM standard_version WHERE id = :id AND deleted_at IS NULL)")
                .param("id", versionId)
                .query(Boolean.class)
                .single();
        return Boolean.TRUE.equals(exists);
    }

    // ------------------------------------------------------------------ 索引任务读取

    public List<IndexableVersion> listIndexableVersions(Long versionIdOrNull) {
        String base = """
                SELECT v.id AS version_id, d.id AS document_id, d.standard_no, d.name AS standard_name,
                       v.version_label, d.industry_code, d.scope
                  FROM standard_version v
                  JOIN standard_document d ON d.id = v.document_id AND d.deleted_at IS NULL
                 WHERE v.deleted_at IS NULL AND v.is_current = true AND v.effect_status = 'EFFECTIVE'
                   AND v.published_at IS NOT NULL
                """;
        if (versionIdOrNull == null) {
            return jdbc.sql(base + " ORDER BY v.id").query(this::mapIndexableVersion).list();
        }
        return jdbc.sql(base + " AND v.id = :versionId")
                .param("versionId", versionIdOrNull)
                .query(this::mapIndexableVersion)
                .list();
    }

    public List<ChunkToEmbed> listChunksForEmbedding(long versionId) {
        return jdbc.sql("""
                        SELECT c.id AS chunk_id, c.clause_id, c.clause_no,
                               CASE WHEN c.embedding_text IS NULL OR btrim(c.embedding_text) = ''
                                    THEN c.content ELSE c.embedding_text END AS embedding_text
                          FROM kb_chunk c
                         WHERE c.standard_version_id = :versionId AND c.deleted_at IS NULL
                         ORDER BY c.clause_no, c.chunk_no, c.id
                        """)
                .param("versionId", versionId)
                .query((rs, rowNum) -> new ChunkToEmbed(
                        rs.getLong("chunk_id"), rs.getLong("clause_id"),
                        rs.getString("clause_no"), rs.getString("embedding_text")))
                .list();
    }

    public Set<Long> indexedChunkIds(long versionId, String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return Set.of();
        }
        List<Long> ids = jdbc.sql("""
                        SELECT e.chunk_id
                          FROM kb_chunk_embedding e
                          JOIN kb_chunk c ON c.id = e.chunk_id
                         WHERE c.standard_version_id = :versionId AND c.deleted_at IS NULL
                           AND e.is_active = true AND e.embedding_model_id = :modelId
                        """)
                .param("versionId", versionId)
                .param("modelId", modelId)
                .query(Long.class)
                .list();
        return Set.copyOf(new LinkedHashSet<>(ids));
    }

    // ------------------------------------------------------------------ 向量写入

    /**
     * 写入某版本向量（调用方在 kb.app 的 @Transactional 方法里调用，保证一个事务）：
     * 每个 chunk 先停用同模型旧 active 行，再插入新行（dim 固定 1024、is_active=true）；最后回写 standard_version 的
     * embedding_model_id / index_version / chunk_count / updated_at。向量维数不是 1024 抛 IllegalArgumentException。
     */
    public int saveVersionEmbeddings(long versionId, String modelId, String indexVersion,
                                     Map<Long, float[]> vectorsByChunkId) {
        int inserted = 0;
        if (vectorsByChunkId != null) {
            for (Map.Entry<Long, float[]> entry : vectorsByChunkId.entrySet()) {
                long chunkId = entry.getKey();
                String vectorLiteral = toVectorLiteral(entry.getValue());
                jdbc.sql("""
                                UPDATE kb_chunk_embedding SET is_active = false
                                 WHERE chunk_id = :chunkId AND embedding_model_id = :modelId AND is_active = true
                                """)
                        .param("chunkId", chunkId)
                        .param("modelId", modelId)
                        .update();
                jdbc.sql("""
                                INSERT INTO kb_chunk_embedding
                                    (chunk_id, embedding_model_id, dim, embedding, index_version, is_active)
                                VALUES (:chunkId, :modelId, 1024, CAST(:vec AS vector), :indexVersion, true)
                                """)
                        .param("chunkId", chunkId)
                        .param("modelId", modelId)
                        .param("vec", vectorLiteral)
                        .param("indexVersion", indexVersion)
                        .update();
                inserted++;
            }
        }
        jdbc.sql("""
                        UPDATE standard_version
                           SET embedding_model_id = :modelId,
                               index_version = :indexVersion,
                               chunk_count = (SELECT count(*) FROM kb_chunk
                                               WHERE standard_version_id = :versionId AND deleted_at IS NULL),
                               updated_at = now()
                         WHERE id = :versionId
                        """)
                .param("modelId", modelId)
                .param("indexVersion", indexVersion)
                .param("versionId", versionId)
                .update();
        return inserted;
    }

    // ------------------------------------------------------------------ 内部工具

    /** 过滤条件（SQL 片段 + 命名参数）。 */
    private record FilterSql(String sql, Map<String, Object> params) {
    }

    private FilterSql filterSql(SearchFilter filter) {
        SearchFilter f = filter == null ? new SearchFilter(null, null, null, false, false, true) : filter;
        StringBuilder sql = new StringBuilder();
        Map<String, Object> params = new LinkedHashMap<>();
        if (f.includeHistory()) {
            sql.append(" AND v.effect_status IN ('EFFECTIVE', 'REPEALED', 'SUPERSEDED')")
                    .append(" AND c.effect_status IN ('EFFECTIVE', 'REPEALED', 'SUPERSEDED')")
                    .append(" AND v.published_at IS NOT NULL");
        } else {
            sql.append(" AND v.is_current = true AND v.effect_status = 'EFFECTIVE'")
                    .append(" AND c.effect_status = 'EFFECTIVE' AND v.published_at IS NOT NULL");
        }
        if (!f.includeCustomUnverified()) {
            sql.append(" AND v.is_custom_unverified = false");
        }
        if (f.libraryIds() != null && !f.libraryIds().isEmpty()) {
            sql.append(" AND d.id IN (:libraryIds)");
            params.put("libraryIds", f.libraryIds());
        }
        if (f.industryCode() != null && !f.industryCode().isBlank()) {
            sql.append(" AND (d.industry_code = :industryCode OR k.industry_code = :industryCode)");
            params.put("industryCode", f.industryCode().trim());
        }
        if (f.domainTag() != null && !f.domainTag().isBlank()) {
            sql.append(" AND c.domain_tags @> CAST(:domainJson AS jsonb)");
            params.put("domainJson", objectMapper.writeValueAsString(List.of(f.domainTag().trim())));
        }
        if (f.mandatoryOnly()) {
            sql.append(" AND k.mandatory = 'MANDATORY'");
        }
        return new FilterSql(sql.toString(), params);
    }

    private static String firstClauseNoToken(List<String> terms) {
        for (String term : terms) {
            boolean hasDigit = false;
            boolean hasSep = false;
            for (int i = 0; i < term.length(); i++) {
                char ch = term.charAt(i);
                if (ch >= '0' && ch <= '9') {
                    hasDigit = true;
                } else if (ch == '-' || ch == '/') {
                    hasSep = true;
                }
            }
            if (hasDigit && hasSep) {
                return term;
            }
        }
        return null;
    }

    /** LIKE 通配符转义（PostgreSQL 默认转义符为反斜杠）。 */
    static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /** 向量字面量：{@code [0.123456,-0.000001,...]}，6 位小数（Locale.ROOT）；维数必须为 1024 且不含 NaN/Infinity。 */
    static String toVectorLiteral(float[] vector) {
        if (vector == null || vector.length != EMBEDDING_DIM) {
            throw new IllegalArgumentException("向量维数必须为 " + EMBEDDING_DIM + "，实际为 "
                    + (vector == null ? "null" : String.valueOf(vector.length)));
        }
        StringBuilder sb = new StringBuilder(vector.length * 10 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            float value = vector[i];
            if (Float.isNaN(value) || Float.isInfinite(value)) {
                throw new IllegalArgumentException("向量包含非法数值（NaN/Infinity），位置 " + i);
            }
            if (i > 0) {
                sb.append(',');
            }
            sb.append(String.format(Locale.ROOT, "%.6f", value));
        }
        return sb.append(']').toString();
    }

    private ChunkHit mapHit(ResultSet rs, int rowNum) throws SQLException {
        List<KbAnchor> anchors = kbJson.fromJsonAnchors(rs.getString("anchors")).stream()
                .map(a -> new KbAnchor(a.page(), a.charStart(), a.charEnd(), a.clauseNoPath(), a.fileId()))
                .toList();
        List<String> domainTags = kbJson.fromJsonStringList(rs.getString("domain_tags"));
        return new ChunkHit(
                rs.getLong("chunk_id"),
                rs.getLong("clause_id"),
                rs.getLong("standard_version_id"),
                rs.getLong("document_id"),
                rs.getString("standard_no"),
                rs.getString("standard_name"),
                rs.getString("version_label"),
                rs.getString("clause_no"),
                rs.getString("clause_title"),
                rs.getShort("clause_level"),
                rs.getString("mandatory"),
                rs.getString("industry_code"),
                domainTags,
                rs.getString("content"),
                rs.getString("text_content"),
                anchors,
                rs.getString("effect_status"),
                rs.getBoolean("is_custom_unverified"),
                nullableDouble(rs, "cosine"),
                nullableDouble(rs, "rank_score"));
    }

    private IndexableVersion mapIndexableVersion(ResultSet rs, int rowNum) throws SQLException {
        return new IndexableVersion(
                rs.getLong("version_id"),
                rs.getLong("document_id"),
                rs.getString("standard_no"),
                rs.getString("standard_name"),
                rs.getString("version_label"),
                rs.getString("industry_code"),
                rs.getString("scope"));
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }
}
