package com.sae.retrieval.api.dto;

/**
 * 检索与索引状态（GET /api/retrieval/status，仅 ADMIN）。
 *
 * <p>scope 为全量过滤（全部已发布且现行的版本、含未官方核验自定义标准）下的统计；indexedChunks 以当前
 * embeddingModelId 为准；glossaryTerms 为术语表词条数（词=别名… 的有效行数）。</p>
 */
public record IndexStatusDto(
        String aiMode,
        String embeddingModelId,
        String chatModelId,
        int documents,
        int versions,
        int clauses,
        int chunks,
        int indexedChunks,
        int glossaryTerms) {
}
