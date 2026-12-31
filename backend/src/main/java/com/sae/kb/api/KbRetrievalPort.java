package com.sae.kb.api;

import java.util.Set;

/**
 * 检索/索引端口（kb 模块唯一对外只读与向量写入入口；实现位于 kb.app，由 retrieval 模块调用）。
 * 只读查询不修改业务表；{@link #saveVersionEmbeddings} 是唯一写入（kb_chunk_embedding + standard_version 索引字段）。
 */
public interface KbRetrievalPort {

    /** 关键词召回：按 terms 做 ILIKE 匹配（content/title/clause_no/standard_no），粗排后取 limit 条；已带详情。 */
    java.util.List<ChunkHit> keywordCandidates(java.util.List<String> terms, String normalizedQuery,
                                               SearchFilter filter, int limit);

    /** 向量近邻：只查 modelId 下 is_active 的向量，cosine = 1 - (embedding <=> query)；已带详情。 */
    java.util.List<ChunkHit> vectorNeighbors(String modelId, float[] queryVector, SearchFilter filter, int limit);

    /** 范围统计；indexedChunks 以 modelId 为准（modelId 可空则按任意模型 active 计数）。 */
    ScopeStats scopeStats(SearchFilter filter, String modelId);

    /** 条款是否存在（用于反馈校验）。 */
    boolean clauseExists(long clauseId);

    /**
     * 取单条“可解读”的条款（F2 条款解读用，m4-spec §3）：仅当前现行版本且已发布、文档未删除的条款。
     * 不存在 / 未发布 / 非现行 → 返回 null。
     */
    InterpretableClause clauseForInterpret(long clauseId);

    /** 可解读条款（含版本与文档题录；publishedAt/effectiveDate 供响应展示）。 */
    record InterpretableClause(long clauseId, String clauseNo, String clauseTitle, int clauseLevel,
            String mandatory, String textContent, java.util.List<KbAnchor> anchors,
            long standardVersionId, String versionLabel, String standardNo, String standardName,
            String effectStatus, boolean isCustomUnverified, java.time.OffsetDateTime publishedAt,
            String effectiveDate, long documentId) {
    }

    /** 待建索引的版本：versionId 为空 → 全部“现行且 EFFECTIVE”的版本；非空 → 该版本（必须已发布，否则空列表）。 */
    java.util.List<IndexableVersion> listIndexableVersions(Long versionIdOrNull);

    /** 某版本待向量化的切片（按 chunk_no 排序）。 */
    java.util.List<ChunkToEmbed> listChunksForEmbedding(long versionId);

    /**
     * 写入某版本的向量（一个事务）：对每个 chunk 先停用同模型旧 active 行再插入新行（index_version、is_active=true），
     * 然后更新 standard_version 的 embedding_model_id / index_version / chunk_count / updated_at。
     * vectorsByChunkId 缺少的 chunk 不写；返回写入行数。
     */
    int saveVersionEmbeddings(long versionId, String modelId, String indexVersion, java.util.Map<Long, float[]> vectorsByChunkId);

    /** 某版本是否存在（索引任务参数校验用）。 */
    boolean versionExists(long versionId);

    /** 取某版本所有 chunkId（评测/诊断用；无嵌入时返回空）。 */
    Set<Long> indexedChunkIds(long versionId, String modelId);

    /** 待索引版本摘要。 */
    record IndexableVersion(long versionId, long documentId, String standardNo, String standardName,
                            String versionLabel, String industryCode, String scope) {
    }

    /** 待向量化的切片。 */
    record ChunkToEmbed(long chunkId, long clauseId, String clauseNo, String embeddingText) {
    }
}
