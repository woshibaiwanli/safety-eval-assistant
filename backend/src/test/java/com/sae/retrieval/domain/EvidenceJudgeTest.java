package com.sae.retrieval.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** EvidenceJudge 纯单测：证据分公式、各拒答条件的顺序与边界、round4。 */
class EvidenceJudgeTest {

    private static final double W_E = 0.6;
    private static final double W_K = 0.4;
    private static final double MIN_EVIDENCE = 0.45;
    private static final double COSINE_FLOOR = 0.50;

    private static EvidenceJudge.Judgement judge(EvidenceJudge.ClauseCandidate... candidates) {
        return EvidenceJudge.judge(List.of(candidates), W_E, W_K, MIN_EVIDENCE, COSINE_FLOOR);
    }

    @Test
    void clauseEvidenceFormulaUsesHalfHitSaturationAndClampsNegativeCosine() {
        // 0.6*0.5 + 0.4*min(3/2,1) = 0.3 + 0.4 = 0.7
        assertThat(EvidenceJudge.clauseEvidence(0.5, 3, W_E, W_K)).isCloseTo(0.7, org.assertj.core.api.Assertions.within(1e-12));
        // 命中 1 个词只算一半：0.6*0.3 + 0.4*0.5 = 0.38
        assertThat(EvidenceJudge.clauseEvidence(0.3, 1, W_E, W_K)).isCloseTo(0.38, org.assertj.core.api.Assertions.within(1e-12));
        // 负 cosine 按 0 计：只算关键词部分
        assertThat(EvidenceJudge.clauseEvidence(-0.8, 2, W_E, W_K)).isCloseTo(0.4, org.assertj.core.api.Assertions.within(1e-12));
        // 无命中无 cosine → 0
        assertThat(EvidenceJudge.clauseEvidence(0.0, 0, W_E, W_K)).isCloseTo(0.0, org.assertj.core.api.Assertions.within(1e-12));
    }

    @Test
    void emptyCandidatesRefuseWithNoCandidates() {
        EvidenceJudge.Judgement j = EvidenceJudge.judge(List.of(), W_E, W_K, MIN_EVIDENCE, COSINE_FLOOR);
        assertThat(j.insufficient()).isTrue();
        assertThat(j.insufficientReason()).isEqualTo(EvidenceJudge.NO_CANDIDATES);
        assertThat(j.top1Cosine()).isZero();
        assertThat(j.keywordHitCount()).isZero();
        assertThat(j.evidenceScore()).isZero();
        assertThat(EvidenceJudge.judge(null, W_E, W_K, MIN_EVIDENCE, COSINE_FLOOR).insufficientReason())
                .isEqualTo(EvidenceJudge.NO_CANDIDATES);
    }

    @Test
    void zeroKeywordHitsAndLowSemanticRefusesEvenIfThresholdIsLow() {
        // 规则 2 优先于规则 3：即使 minEvidenceScore 很低（0.05），无关键词命中且 cosine < 0.50 仍拒答
        EvidenceJudge.Judgement j = EvidenceJudge.judge(
                List.of(new EvidenceJudge.ClauseCandidate(1L, 0.49, 0)), W_E, W_K, 0.05, COSINE_FLOOR);
        assertThat(j.insufficientReason()).isEqualTo(EvidenceJudge.NO_KEYWORD_AND_LOW_SEMANTIC);
        assertThat(j.top1Cosine()).isEqualTo(0.49);
        assertThat(j.keywordHitCount()).isZero();
        assertThat(j.evidenceScore()).isEqualTo(0.294);
    }

    @Test
    void cosineFloorIsInclusiveAndFallsThroughToEvidenceScore() {
        // cosine 正好 0.50（不小于 floor）→ 不触发规则 2；evidence = 0.6*0.5 = 0.3 < 0.45 → LOW_EVIDENCE_SCORE
        EvidenceJudge.Judgement j = judge(new EvidenceJudge.ClauseCandidate(1L, 0.50, 0));
        assertThat(j.insufficientReason()).isEqualTo(EvidenceJudge.LOW_EVIDENCE_SCORE);
        assertThat(j.evidenceScore()).isEqualTo(0.3);

        // cosine 0.75、无关键词：0.6*0.75 = 0.45 → 不小于阈值 → 通过
        EvidenceJudge.Judgement pass = judge(new EvidenceJudge.ClauseCandidate(1L, 0.75, 0));
        assertThat(pass.insufficient()).isFalse();
        assertThat(pass.insufficientReason()).isNull();
        assertThat(pass.evidenceScore()).isEqualTo(0.45);
        assertThat(pass.top1Cosine()).isEqualTo(0.75);
    }

    @Test
    void evidenceScoreBoundaryAndKeywordSaturation() {
        // 命中 2 个词即饱和：0.6*0.1 + 0.4 = 0.46 ≥ 0.45 → 通过
        EvidenceJudge.Judgement pass = judge(new EvidenceJudge.ClauseCandidate(1L, 0.1, 2));
        assertThat(pass.insufficient()).isFalse();
        assertThat(pass.evidenceScore()).isEqualTo(0.46);
        assertThat(pass.keywordHitCount()).isEqualTo(2);

        // 命中 3 个词与 2 个词证据分相同（饱和）
        assertThat(judge(new EvidenceJudge.ClauseCandidate(1L, 0.1, 3)).evidenceScore()).isEqualTo(0.46);

        // 命中 1 个词：0.6*0.3 + 0.2 = 0.38 < 0.45 → LOW_EVIDENCE_SCORE
        EvidenceJudge.Judgement low = judge(new EvidenceJudge.ClauseCandidate(1L, 0.3, 1));
        assertThat(low.insufficientReason()).isEqualTo(EvidenceJudge.LOW_EVIDENCE_SCORE);
        assertThat(low.evidenceScore()).isEqualTo(0.38);
    }

    @Test
    void globalMetricsAreMaxOverAllCandidates() {
        EvidenceJudge.Judgement j = judge(
                new EvidenceJudge.ClauseCandidate(1L, 0.20, 1),   // ev = 0.12 + 0.2 = 0.32
                new EvidenceJudge.ClauseCandidate(2L, 0.35, 2),   // ev = 0.21 + 0.4 = 0.61
                new EvidenceJudge.ClauseCandidate(3L, 0.40, 0));  // ev = 0.24
        assertThat(j.insufficient()).isFalse();
        assertThat(j.top1Cosine()).isEqualTo(0.40);
        assertThat(j.keywordHitCount()).isEqualTo(2);
        assertThat(j.evidenceScore()).isEqualTo(0.61);
    }

    @Test
    void negativeCosineIsClampedForTop1AndEvidence() {
        EvidenceJudge.Judgement j = judge(new EvidenceJudge.ClauseCandidate(1L, -0.9, 2));
        assertThat(j.top1Cosine()).isZero();
        assertThat(j.evidenceScore()).isEqualTo(0.4);
        assertThat(j.insufficientReason()).isEqualTo(EvidenceJudge.LOW_EVIDENCE_SCORE);
    }

    @Test
    void evidenceScoreIsRoundedToFourDecimals() {
        // 0.6*0.123456 + 0 = 0.0740736 → 0.0741
        EvidenceJudge.Judgement j = judge(new EvidenceJudge.ClauseCandidate(1L, 0.123456, 0));
        assertThat(j.top1Cosine()).isEqualTo(0.1235);
        assertThat(j.evidenceScore()).isEqualTo(0.0741);
    }

    @Test
    void exactClauseNumberMatchCountsAsTwoHits() {
        // 契约 §3.4 第 6 步补充：查询里出现完整条款号且与条款 clauseNo 忽略大小写相等时，该词在证据分里按 2 个命中计
        // （matchedTerms 列表仍只列一次）
        assertThat(EvidenceJudge.effectiveHits(List.of("syn-lxfd-04-001"), "SYN-LXFD-04-001")).isEqualTo(2);
        assertThat(EvidenceJudge.effectiveHits(List.of("syn-lxfd-04-001", "灭火器", "检查"), "SYN-LXFD-04-001"))
                .isEqualTo(4);
        // 非精确相等不加计（仅子串/其它条款号）
        assertThat(EvidenceJudge.effectiveHits(List.of("syn-lxfd-04-001"), "SYN-LXFD-04-002")).isEqualTo(1);
        assertThat(EvidenceJudge.effectiveHits(List.of("检查"), "SYN-LXFD-04-001")).isEqualTo(1);
        assertThat(EvidenceJudge.effectiveHits(List.of(), "SYN-LXFD-04-001")).isZero();
        assertThat(EvidenceJudge.effectiveHits(null, "SYN-LXFD-04-001")).isZero();
        assertThat(EvidenceJudge.effectiveHits(List.of("检查"), null)).isEqualTo(1);

        // 通过 ClauseCandidate.of 构造：仅 1 个命中词（恰好是条款号）→ 按 2 计 → 关键词项拿满 0.4
        EvidenceJudge.ClauseCandidate exact = EvidenceJudge.ClauseCandidate.of(1L, 0.30, List.of("syn-lxfd-04-001"),
                "SYN-LXFD-04-001");
        assertThat(exact.clauseKeywordHits()).isEqualTo(2);
        EvidenceJudge.Judgement pass = judge(exact);
        assertThat(pass.insufficient()).isFalse();
        assertThat(pass.keywordHitCount()).isEqualTo(2);
        // 0.6*0.30 + 0.4*min(2/2,1) = 0.58
        assertThat(pass.evidenceScore()).isEqualTo(0.58);

        // 对照：同一 cosine 但只是普通 1 个命中词（非条款号）→ 0.6*0.30 + 0.4*0.5 = 0.38 < 0.45 → LOW_EVIDENCE_SCORE
        EvidenceJudge.ClauseCandidate plain = EvidenceJudge.ClauseCandidate.of(2L, 0.30, List.of("检查"), "SYN-LXFD-04-001");
        assertThat(plain.clauseKeywordHits()).isEqualTo(1);
        assertThat(judge(plain).insufficientReason()).isEqualTo(EvidenceJudge.LOW_EVIDENCE_SCORE);
    }

    @Test
    void round4RoundsHalfUpAndGuardsSpecialValues() {
        assertThat(EvidenceJudge.round4(0.123456)).isEqualTo(0.1235);
        assertThat(EvidenceJudge.round4(0.12344)).isEqualTo(0.1234);
        assertThat(EvidenceJudge.round4(0.61234)).isEqualTo(0.6123);
        assertThat(EvidenceJudge.round4(0.0)).isZero();
        assertThat(EvidenceJudge.round4(Double.NaN)).isZero();
        assertThat(EvidenceJudge.round4(Double.POSITIVE_INFINITY)).isZero();
        assertThat(EvidenceJudge.round4(1.0)).isEqualTo(1.0);
    }
}
