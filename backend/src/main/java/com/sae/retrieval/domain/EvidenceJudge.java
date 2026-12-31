package com.sae.retrieval.domain;

import java.util.List;

/**
 * 证据阈值判定（纯 Java，确定性）：阈值未过的候选**不调重排模型**，直接按 insufficientReason 拒答。
 *
 * <p>口径（契约 §0.4）：</p>
 * <ul>
 *   <li>clauseEvidence = wE * clauseTop1Cosine + wK * min(clauseKeywordHits / 2, 1)；</li>
 *   <li>top1Cosine = 各候选条款的最大 cosine（负值按 0 计；无候选为 0）；</li>
 *   <li>keywordHitCount = 各候选条款命中去重查询词数的最大值；</li>
 *   <li>evidenceScore = max(clauseEvidence)（保留 4 位小数）；</li>
 *   <li>判定顺序：① 候选为空 → NO_CANDIDATES；② maxKeywordHits == 0 且 top1Cosine &lt; top1CosineFloor →
 *       NO_KEYWORD_AND_LOW_SEMANTIC；③ evidenceScore &lt; minEvidenceScore → LOW_EVIDENCE_SCORE；否则通过（返回 null）。</li>
 * </ul>
 * <p>比较与输出一律使用四舍五入到 4 位小数后的值，保证“页面展示的分数能解释判定”。</p>
 */
public final class EvidenceJudge {

    public static final String NO_CANDIDATES = "NO_CANDIDATES";
    public static final String NO_KEYWORD_AND_LOW_SEMANTIC = "NO_KEYWORD_AND_LOW_SEMANTIC";
    public static final String LOW_EVIDENCE_SCORE = "LOW_EVIDENCE_SCORE";
    /** 重排成功但全部候选 NONE（由编排层判定，不在此类产生）。 */
    public static final String RERANK_NONE = "RERANK_NONE";
    /** 重排成功但最高仅 WEAK 且整体 confidence=LOW（由编排层判定，不在此类产生）。 */
    public static final String RERANK_WEAK_LOW = "RERANK_WEAK_LOW";

    /** 单个候选条款的证据输入：clauseTop1Cosine 为该条款在向量通道的最大 cosine（缺/无向量通道为 0）；clauseKeywordHits 为有效命中数（见 {@link EvidenceJudge#effectiveHits}）。 */
    public record ClauseCandidate(long clauseId, double clauseTop1Cosine, int clauseKeywordHits) {

        /**
         * 由命中词与条款号构造：有效命中数 = 去重命中词数 + 精确等于该条款 clauseNo（忽略大小写）的词数
         * ——查询里出现完整条款号时该词按 2 个命中计（matchedTerms 列表仍只列一次）。
         */
        public static ClauseCandidate of(long clauseId, double clauseTop1Cosine, List<String> matchedTerms,
                                         String clauseNo) {
            return new ClauseCandidate(clauseId, clauseTop1Cosine, effectiveHits(matchedTerms, clauseNo));
        }
    }

    /**
     * 有效命中数（契约 §3.4 第 6 步补充）：matchedTerms 去重词数 + 精确命中该条款 clauseNo（忽略大小写）的词数。
     * 例：matchedTerms=[syn-lxfd-04-001] 且 clauseNo=syn-lxfd-04-001 → 1 + 1 = 2（证据分关键词项拿满 0.4）。
     */
    public static int effectiveHits(List<String> matchedTerms, String clauseNo) {
        if (matchedTerms == null || matchedTerms.isEmpty()) {
            return 0;
        }
        String target = clauseNo == null ? null : clauseNo.trim();
        int hits = 0;
        for (String term : matchedTerms) {
            if (term == null || term.isBlank()) {
                continue;
            }
            hits++;
            if (target != null && !target.isEmpty() && term.trim().equalsIgnoreCase(target)) {
                hits++;
            }
        }
        return hits;
    }

    /** 判定结果：insufficientReason 为 null 表示阈值通过、可进入重排。 */
    public record Judgement(double top1Cosine, int keywordHitCount, double evidenceScore, String insufficientReason) {

        public boolean insufficient() {
            return insufficientReason != null;
        }
    }

    private EvidenceJudge() {
    }

    /** 单条款证据分：wE * cos + wK * min(hits / 2, 1)；cos 负值按 0 计。 */
    public static double clauseEvidence(double clauseTop1Cosine, int clauseKeywordHits, double embeddingWeight,
                                        double keywordWeight) {
        double cosine = Math.max(0.0, clauseTop1Cosine);
        int hits = Math.max(0, clauseKeywordHits);
        return embeddingWeight * cosine + keywordWeight * Math.min(hits / 2.0, 1.0);
    }

    /** 全局判定（四参顺序：wE、wK、minEvidenceScore、top1CosineFloor）。 */
    public static Judgement judge(List<ClauseCandidate> candidates, double embeddingWeight, double keywordWeight,
                                  double minEvidenceScore, double top1CosineFloor) {
        if (candidates == null || candidates.isEmpty()) {
            return new Judgement(0.0, 0, 0.0, NO_CANDIDATES);
        }
        double top1Cosine = 0.0;
        int maxHits = 0;
        double maxEvidence = Double.NEGATIVE_INFINITY;
        for (ClauseCandidate candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            double cosine = Math.max(0.0, candidate.clauseTop1Cosine());
            int hits = Math.max(0, candidate.clauseKeywordHits());
            top1Cosine = Math.max(top1Cosine, cosine);
            maxHits = Math.max(maxHits, hits);
            maxEvidence = Math.max(maxEvidence, clauseEvidence(cosine, hits, embeddingWeight, keywordWeight));
        }
        double top1Rounded = round4(top1Cosine);
        double evidenceRounded = round4(maxEvidence == Double.NEGATIVE_INFINITY ? 0.0 : maxEvidence);
        String reason = null;
        if (maxHits == 0 && top1Rounded < top1CosineFloor) {
            reason = NO_KEYWORD_AND_LOW_SEMANTIC;
        } else if (evidenceRounded < minEvidenceScore) {
            reason = LOW_EVIDENCE_SCORE;
        }
        return new Judgement(top1Rounded, maxHits, evidenceRounded, reason);
    }

    /** 四舍五入保留 4 位小数（Math.round(x * 10000) / 10000.0）；NaN/Infinity 归 0。 */
    public static double round4(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return 0.0;
        }
        return Math.round(value * 10000.0) / 10000.0;
    }
}
