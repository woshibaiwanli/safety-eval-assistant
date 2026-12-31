package com.sae.retrieval.api.dto;

import java.util.List;

/**
 * /test 返回的候选原始分数（前 candidateLimit 条候选，按候选顺序）。
 *
 * @param clauseId       条款 id（字符串）
 * @param clauseNo       展示条款号
 * @param chunkId        代表 chunk id（字符串）
 * @param rrf            代表 chunk 的 RRF 融合分（4 位小数）
 * @param keywordRank    代表 chunk 在关键词通道的名次（1 基；未命中 null）
 * @param vectorRank     代表 chunk 在向量通道的名次（1 基；未命中 null）
 * @param cosine         该条款最大 cosine（无向量命中 null）
 * @param keywordHits    命中的去重查询词数
 * @param matchedTerms   命中的查询词
 * @param clauseEvidence 条款证据分（4 位小数）
 */
public record RawScore(
        String clauseId,
        String clauseNo,
        String chunkId,
        double rrf,
        Integer keywordRank,
        Integer vectorRank,
        Double cosine,
        int keywordHits,
        List<String> matchedTerms,
        double clauseEvidence) {
}
