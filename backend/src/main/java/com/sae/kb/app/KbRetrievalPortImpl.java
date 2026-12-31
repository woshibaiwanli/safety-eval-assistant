package com.sae.kb.app;

import com.sae.kb.api.ChunkHit;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.kb.api.ScopeStats;
import com.sae.kb.api.SearchFilter;
import com.sae.kb.infra.KbRetrievalQuery;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 检索/索引端口实现（kb 模块对外唯一实现，供 retrieval 模块调用）：
 * 只读查询委托 {@link KbRetrievalQuery}；唯一写入 {@link #saveVersionEmbeddings} 在 app 层开启事务（ArchUnit：@Transactional 只在 app）。
 */
@Service
public class KbRetrievalPortImpl implements KbRetrievalPort {

    private final KbRetrievalQuery query;

    public KbRetrievalPortImpl(KbRetrievalQuery query) {
        this.query = query;
    }

    @Override
    public List<ChunkHit> keywordCandidates(List<String> terms, String normalizedQuery, SearchFilter filter,
                                            int limit) {
        return query.keywordCandidates(terms, normalizedQuery, filter, limit);
    }

    @Override
    public List<ChunkHit> vectorNeighbors(String modelId, float[] queryVector, SearchFilter filter, int limit) {
        return query.vectorNeighbors(modelId, queryVector, filter, limit);
    }

    @Override
    public ScopeStats scopeStats(SearchFilter filter, String modelId) {
        return query.scopeStats(filter, modelId);
    }

    @Override
    public boolean clauseExists(long clauseId) {
        return query.clauseExists(clauseId);
    }

    @Override
    public InterpretableClause clauseForInterpret(long clauseId) {
        return query.clauseForInterpret(clauseId);
    }

    @Override
    public List<IndexableVersion> listIndexableVersions(Long versionIdOrNull) {
        return query.listIndexableVersions(versionIdOrNull);
    }

    @Override
    public List<ChunkToEmbed> listChunksForEmbedding(long versionId) {
        return query.listChunksForEmbedding(versionId);
    }

    @Override
    @Transactional
    public int saveVersionEmbeddings(long versionId, String modelId, String indexVersion,
                                     Map<Long, float[]> vectorsByChunkId) {
        return query.saveVersionEmbeddings(versionId, modelId, indexVersion, vectorsByChunkId);
    }

    @Override
    public boolean versionExists(long versionId) {
        return query.versionExists(versionId);
    }

    @Override
    public Set<Long> indexedChunkIds(long versionId, String modelId) {
        return query.indexedChunkIds(versionId, modelId);
    }
}
