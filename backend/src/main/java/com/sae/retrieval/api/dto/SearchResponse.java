package com.sae.retrieval.api.dto;

import com.sae.ai.api.AiEnvelope;
import com.sae.kb.api.ScopeStats;
import java.util.List;

/**
 * 检索响应（POST /api/retrieval/search 与 /test 共用；字段名见契约 §3.4，不得改名）。
 *
 * @param query                用户原始问题
 * @param ai                   统一 AI 信封（aiStatus / aiCallId / confidence / citations / warnings / suggestedActions / degraded / degradeReason）
 * @param items                候选条款（拒答时为空数组；/test 与 /search 同结构）
 * @param topScore             = evidenceScore（4 位小数）
 * @param threshold            生效的 min-evidence-score 阈值
 * @param insufficientEvidence 是否拒答（= ai.aiStatus == INSUFFICIENT_EVIDENCE）
 * @param insufficientReason   拒答原因码（NO_CANDIDATES / NO_KEYWORD_AND_LOW_SEMANTIC / LOW_EVIDENCE_SCORE / RERANK_NONE / RERANK_WEAK_LOW）
 * @param top1Cosine           向量通道候选的最大 cosine（无向量通道为 0；4 位小数）
 * @param keywordHitCount      全局命中的去重查询词数最大值
 * @param evidenceScore        全局证据分 = max(clauseEvidence)（4 位小数）
 * @param searchScope          已检索范围统计（documents/versions/clauses/chunks/indexedChunks）
 * @param expandedTerms        术语表扩展出来的检索词（不改写原始 query）
 * @param retrievalLogId       retrieval_log 主键（字符串）
 * @param degraded             是否降级（拒答、重排失败或向量通道失败）
 * @param degradeReason        降级原因码（INSUFFICIENT_EVIDENCE / AI_* / EMBEDDING_UNAVAILABLE）
 * @param tookMs               全程耗时（毫秒）
 * @param timing               分阶段耗时
 * @param rawScores            仅 /test 返回：前 candidateLimit 条候选的原始分数（/search 恒为 null）
 */
public record SearchResponse(
        String query,
        AiEnvelope ai,
        List<SearchItem> items,
        double topScore,
        double threshold,
        boolean insufficientEvidence,
        String insufficientReason,
        double top1Cosine,
        int keywordHitCount,
        double evidenceScore,
        ScopeStats searchScope,
        List<String> expandedTerms,
        String retrievalLogId,
        boolean degraded,
        String degradeReason,
        int tookMs,
        TimingDto timing,
        List<RawScore> rawScores) {
}
