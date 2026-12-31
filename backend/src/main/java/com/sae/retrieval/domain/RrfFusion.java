package com.sae.retrieval.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * RRF（Reciprocal Rank Fusion，纯 Java）：把关键词通道与向量通道的排名融合成一路。
 *
 * <p>rrf = Σ 1 / (k + rank_i)，rank 为 1 基名次（k 默认 {@value #DEFAULT_K}）；同一 chunk 两路都命中只出一行，
 * source 由调用方按 keywordRank / vectorRank 是否为空判断（都中 → BOTH，仅 keyword → KEYWORD，否则 VECTOR）。
 * 排序：rrf 降序 → keywordRank 升序（null 排后）→ vectorRank 升序（null 排后）→ chunkId 升序。</p>
 */
public final class RrfFusion {

    /** 默认 RRF 常数 k（与 sae.retrieval.rrf-k 默认值一致）。 */
    public static final int DEFAULT_K = 60;

    /** 融合后的一条（chunkId 唯一）。 */
    public record Fused(long chunkId, double rrf, Integer keywordRank, Integer vectorRank) {

        /** 两路都命中。 */
        public boolean fromBoth() {
            return keywordRank != null && vectorRank != null;
        }

        /** 调用方判断来源：两路都中 → BOTH；仅关键词 → KEYWORD；否则 VECTOR。 */
        public String source() {
            if (keywordRank != null && vectorRank != null) {
                return "BOTH";
            }
            return keywordRank != null ? "KEYWORD" : "VECTOR";
        }
    }

    private RrfFusion() {
    }

    /**
     * 融合两路有序 chunkId 列表（顺序即名次，1 基；同一列表内重复 id 只取首次出现的名次）。
     *
     * @param keywordChunkIds 关键词通道 chunkId（按相关度降序）
     * @param vectorChunkIds  向量通道 chunkId（按 cosine 降序）
     * @param k               RRF 常数（必须为正整数）
     */
    public static List<Fused> fuse(List<Long> keywordChunkIds, List<Long> vectorChunkIds, int k) {
        if (k <= 0) {
            throw new IllegalArgumentException("RRF 常数 k 必须为正整数，实际为 " + k);
        }
        Map<Long, Integer> keywordRanks = ranks(keywordChunkIds);
        Map<Long, Integer> vectorRanks = ranks(vectorChunkIds);
        LinkedHashSet<Long> chunkIds = new LinkedHashSet<>();
        chunkIds.addAll(keywordRanks.keySet());
        chunkIds.addAll(vectorRanks.keySet());
        List<Fused> fused = new ArrayList<>(chunkIds.size());
        for (Long chunkId : chunkIds) {
            Integer keywordRank = keywordRanks.get(chunkId);
            Integer vectorRank = vectorRanks.get(chunkId);
            double rrf = 0.0;
            if (keywordRank != null) {
                rrf += 1.0 / (k + keywordRank);
            }
            if (vectorRank != null) {
                rrf += 1.0 / (k + vectorRank);
            }
            fused.add(new Fused(chunkId, rrf, keywordRank, vectorRank));
        }
        fused.sort(Comparator.comparingDouble(Fused::rrf).reversed()
                .thenComparing(Fused::keywordRank, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Fused::vectorRank, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingLong(Fused::chunkId));
        return List.copyOf(fused);
    }

    /** chunkId → 1 基名次（首次出现为准；忽略 null id）。 */
    private static Map<Long, Integer> ranks(List<Long> chunkIds) {
        Map<Long, Integer> ranks = new LinkedHashMap<>();
        if (chunkIds == null) {
            return ranks;
        }
        int rank = 0;
        for (Long chunkId : chunkIds) {
            rank++;
            if (chunkId != null) {
                ranks.putIfAbsent(chunkId, rank);
            }
        }
        return ranks;
    }
}
