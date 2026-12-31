package com.sae.retrieval.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;

/** RrfFusion 纯单测：两路排名、同 chunk 去重、排序与并列、k=60 公式。 */
class RrfFusionTest {

    @Test
    void fusesTwoChannelsWithK60AndDedupesSameChunk() {
        // 关键词：[10,20,30]；向量：[20,10,40]
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(10L, 20L, 30L), List.of(20L, 10L, 40L), 60);

        // 4 个不同 chunk（10/20 两路都中只出一行）
        assertThat(fused).extracting(RrfFusion.Fused::chunkId).containsExactly(10L, 20L, 30L, 40L);

        // 10 与 20 的 rrf 相同（1/61 + 1/62），并列时按 keywordRank 升序：10（关键词第 1）在前
        RrfFusion.Fused first = fused.get(0);
        RrfFusion.Fused second = fused.get(1);
        assertThat(first.chunkId()).isEqualTo(10L);
        assertThat(first.keywordRank()).isEqualTo(1);
        assertThat(first.vectorRank()).isEqualTo(2);
        assertThat(first.rrf()).isCloseTo(1.0 / 61 + 1.0 / 62, within(1e-12));
        assertThat(first.fromBoth()).isTrue();
        assertThat(first.source()).isEqualTo("BOTH");
        assertThat(second.chunkId()).isEqualTo(20L);
        assertThat(second.keywordRank()).isEqualTo(2);
        assertThat(second.vectorRank()).isEqualTo(1);
        assertThat(second.rrf()).isCloseTo(first.rrf(), within(1e-12));

        // 30（仅关键词第 3）与 40（仅向量第 3）rrf 相同（1/63）；并列时 keywordRank 非空在前（null 排后）
        RrfFusion.Fused third = fused.get(2);
        RrfFusion.Fused fourth = fused.get(3);
        assertThat(third.chunkId()).isEqualTo(30L);
        assertThat(third.keywordRank()).isEqualTo(3);
        assertThat(third.vectorRank()).isNull();
        assertThat(third.rrf()).isCloseTo(1.0 / 63, within(1e-12));
        assertThat(third.source()).isEqualTo("KEYWORD");
        assertThat(fourth.chunkId()).isEqualTo(40L);
        assertThat(fourth.keywordRank()).isNull();
        assertThat(fourth.vectorRank()).isEqualTo(3);
        assertThat(fourth.rrf()).isCloseTo(1.0 / 63, within(1e-12));
        assertThat(fourth.source()).isEqualTo("VECTOR");
    }

    @Test
    void singleChannelKeepsRankOrder() {
        List<RrfFusion.Fused> keywordOnly = RrfFusion.fuse(List.of(5L, 3L, 9L), List.of(), 60);
        assertThat(keywordOnly).extracting(RrfFusion.Fused::chunkId).containsExactly(5L, 3L, 9L);
        assertThat(keywordOnly).extracting(RrfFusion.Fused::keywordRank).containsExactly(1, 2, 3);
        assertThat(keywordOnly).allSatisfy(f -> {
            assertThat(f.vectorRank()).isNull();
            assertThat(f.source()).isEqualTo("KEYWORD");
        });

        List<RrfFusion.Fused> vectorOnly = RrfFusion.fuse(null, List.of(7L, 8L), 60);
        assertThat(vectorOnly).extracting(RrfFusion.Fused::chunkId).containsExactly(7L, 8L);
        assertThat(vectorOnly).allSatisfy(f -> {
            assertThat(f.keywordRank()).isNull();
            assertThat(f.source()).isEqualTo("VECTOR");
        });
    }

    @Test
    void duplicateIdsInOneChannelUseFirstRank() {
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(1L, 1L, 2L), List.of(1L), 60);
        assertThat(fused).extracting(RrfFusion.Fused::chunkId).containsExactly(1L, 2L);
        assertThat(fused.get(0).keywordRank()).isEqualTo(1);
        assertThat(fused.get(0).rrf()).isCloseTo(1.0 / 61 + 1.0 / 61, within(1e-12));
        assertThat(fused.get(1).keywordRank()).isEqualTo(3);
    }

    @Test
    void higherRankSumWinsAndChunkIdBreaksFullTies() {
        // A=100：关键词 1 + 向量 3（1/61+1/63≈0.0322665）；B=200：关键词 2 + 向量 1（1/62+1/61≈0.0325225）
        // → B 更大；C=300：仅向量 2（1/62≈0.0161）排最后
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(100L, 200L), List.of(200L, 300L, 100L), 60);
        assertThat(fused.get(0).chunkId()).isEqualTo(200L);
        assertThat(fused.get(1).chunkId()).isEqualTo(100L);
        assertThat(fused.get(2).chunkId()).isEqualTo(300L);

        // 完全并列（关键词第 1 与向量第 1 的两条不同 chunk 不存在；这里用同一排名构造 rrf 相同且名次相同的情形）
        List<RrfFusion.Fused> tie = RrfFusion.fuse(List.of(9L), List.of(9L), 60);
        assertThat(tie).hasSize(1);
        assertThat(tie.get(0).rrf()).isCloseTo(2.0 / 61, within(1e-12));
    }

    @Test
    void emptyInputsReturnEmptyListAndInvalidKIsRejected() {
        assertThat(RrfFusion.fuse(List.of(), List.of(), 60)).isEmpty();
        assertThat(RrfFusion.fuse(null, null, 60)).isEmpty();
        assertThatThrownBy(() -> RrfFusion.fuse(List.of(1L), List.of(), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RrfFusion.fuse(List.of(1L), List.of(), -5))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void smallerKAmplifiesRankDifferences() {
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(1L, 2L), List.of(), 1);
        assertThat(fused.get(0).rrf()).isCloseTo(1.0 / 2, within(1e-12));
        assertThat(fused.get(1).rrf()).isCloseTo(1.0 / 3, within(1e-12));
    }
}
