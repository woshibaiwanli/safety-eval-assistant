package com.sae.retrieval.api.dto;

import java.util.List;

/**
 * 候选条款的分数拆解（契约 §3.4）。
 *
 * @param rrf            代表 chunk 的 RRF 融合分（4 位小数；与 SearchItem.score 相同）
 * @param keywordRank    该条款在关键词通道的最小名次（1 基；未命中为 null）
 * @param vectorRank     该条款在向量通道的最小名次（1 基；未命中为 null）
 * @param keywordHits    该条款全文/标题/条款号中命中的去重查询词数
 * @param matchedTerms   命中的查询词（保持 terms 顺序）
 * @param cosine         该条款所有命中 chunk 的最大 cosine（无向量命中为 null）
 * @param clauseEvidence wE * cosine + wK * min(keywordHits / 2, 1)（4 位小数；负 cosine 按 0 计）
 */
public record ScoreBreakdown(
        double rrf,
        Integer keywordRank,
        Integer vectorRank,
        int keywordHits,
        List<String> matchedTerms,
        Double cosine,
        double clauseEvidence) {
}
