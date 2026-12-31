package com.sae.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link EvalMetrics} 的纯单测（不启动 Spring、不依赖 Docker）。
 *
 * <p>覆盖：引文归一化（NFKC / 全半角 / 空白折叠 / 横线统一 / 零宽字符）、引文子串判定、
 * Top-K 召回、MRR@K、拒答正确率、误拒率、引用累计器、阈值判定与“样本数不足”的保守判定。</p>
 */
class EvalMetricsTest {

    // ------------------------------------------------------------------ 归一化与引文

    @Test
    void normalizeHandlesNullAndEmpty() {
        assertThat(EvalMetrics.normalizeForQuoteMatch(null)).isEmpty();
        assertThat(EvalMetrics.normalizeForQuoteMatch("")).isEmpty();
        assertThat(EvalMetrics.normalizeForQuoteMatch("   \t\n　")).isEmpty();
    }

    @Test
    void normalizeFoldsFullWidthToHalfWidthViaNfkc() {
        assertThat(EvalMetrics.normalizeForQuoteMatch("ＡＢＣ１２３（合成）")).isEqualTo("ABC123(合成)");
        assertThat(EvalMetrics.normalizeForQuoteMatch("ｓｙｎ－ｌｘｆｄ－０４－００１")).isEqualTo("syn-lxfd-04-001");
    }

    @Test
    void normalizeCollapsesAllKindsOfWhitespace() {
        assertThat(EvalMetrics.normalizeForQuoteMatch("  每台\t风力\n发电　机组  "))
                .isEqualTo("每台 风力 发电 机组");
        assertThat(EvalMetrics.normalizeForQuoteMatch("压力\u00A0异常")).isEqualTo("压力 异常");
        assertThat(EvalMetrics.normalizeForQuoteMatch("a\r\nb")).isEqualTo("a b");
    }

    @Test
    void normalizeUnifiesDashes() {
        assertThat(EvalMetrics.normalizeForQuoteMatch("1—2–3−4‐5‑6‒7―8")).isEqualTo("1-2-3-4-5-6-7-8");
    }

    @Test
    void normalizeRemovesZeroWidthCharacters() {
        assertThat(EvalMetrics.normalizeForQuoteMatch("灭\u200B火\uFEFF器\u200C\u200D\u2060")).isEqualTo("灭火器");
    }

    @Test
    void normalizeKeepsPunctuationAndCaseAndIsIdempotent() {
        String raw = "  每台机组应配置不少于两具灭火器，压力异常时应记录并立即更换（合成）。  ";
        String once = EvalMetrics.normalizeForQuoteMatch(raw);
        // NFKC 会把全角逗号/括号转成半角；不做大小写折叠、不删标点
        assertThat(once).isEqualTo("每台机组应配置不少于两具灭火器,压力异常时应记录并立即更换(合成)。");
        assertThat(EvalMetrics.normalizeForQuoteMatch("ABC，def。")).isEqualTo("ABC,def。");
        // 幂等
        assertThat(EvalMetrics.normalizeForQuoteMatch(once)).isEqualTo(once);
    }

    @Test
    void quoteSubstringAcceptsExactAndNormalizedMatches() {
        String clause = "每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器，并固定在便于取用的位置。";
        assertThat(EvalMetrics.isQuoteSubstring("应配置不少于两具手提式干粉灭火器", clause)).isTrue();
        // 空白折叠：正文里的换行/多空格与引文里的单空格归一后一致即为子串
        String spacedClause = "机舱内 应配置  不少于两具\n手提式干粉灭火器";
        assertThat(EvalMetrics.isQuoteSubstring("机舱内 应配置 不少于两具 手提式干粉灭火器", spacedClause)).isTrue();
        assertThat(EvalMetrics.isQuoteSubstring("机舱内\u3000应配置\t不少于两具 手提式干粉灭火器", spacedClause)).isTrue();
        // 归一化只折叠空白、不删除空白：引文中间多出的空白不会被吞掉
        assertThat(EvalMetrics.isQuoteSubstring("机舱内\n应配置不少于两具", clause)).isFalse();
        // 全角/零宽/横线差异归一后仍为子串
        assertThat(EvalMetrics.isQuoteSubstring("每台机组", "每台\u200B机组应配置")).isTrue();
        assertThat(EvalMetrics.isQuoteSubstring("1—2 分", "区间为 1-2 分，按次计")).isTrue();
        assertThat(EvalMetrics.isQuoteSubstring("灭火器\uFEFF", clause)).isTrue();
    }

    @Test
    void quoteSubstringRejectsNonSubstringAndBlankInputs() {
        String clause = "每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器。";
        assertThat(EvalMetrics.isQuoteSubstring("必须更换灭火器", clause)).isFalse();
        assertThat(EvalMetrics.isQuoteSubstring("不少于三具", clause)).isFalse();
        assertThat(EvalMetrics.isQuoteSubstring(null, clause)).isFalse();
        assertThat(EvalMetrics.isQuoteSubstring("", clause)).isFalse();
        assertThat(EvalMetrics.isQuoteSubstring("   ", clause)).isFalse();
        assertThat(EvalMetrics.isQuoteSubstring("灭火器", null)).isFalse();
        assertThat(EvalMetrics.isQuoteSubstring("灭火器", "")).isFalse();
        // 引文比正文长
        assertThat(EvalMetrics.isQuoteSubstring(clause + "补充", clause)).isFalse();
    }

    // ------------------------------------------------------------------ 召回 / MRR / 拒答 / 误拒

    @Test
    void topKRecallHandlesEmptyAllHitAllMissAndBoundaries() {
        assertThat(EvalMetrics.topKRecall(List.of())).isZero();
        assertThat(EvalMetrics.topKRecall(null)).isZero();
        assertThat(EvalMetrics.topKRecall(List.of(true, true, true))).isEqualTo(1.0);
        assertThat(EvalMetrics.topKRecall(List.of(false, false))).isZero();

        // 34/40 = 0.85 恰好达标
        List<Boolean> thirtyFourOfForty = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            thirtyFourOfForty.add(i < 34);
        }
        assertThat(EvalMetrics.topKRecall(thirtyFourOfForty)).isCloseTo(0.85, within(1e-12));

        // null 视为未命中
        assertThat(EvalMetrics.topKRecall(Arrays.asList(true, null, false, Boolean.TRUE))).isEqualTo(0.5);
    }

    @Test
    void mrrAtKComputesMeanReciprocalRankWithinK() {
        // [1,2,3] @5 → (1 + 1/2 + 1/3) / 3
        assertThat(EvalMetrics.mrrAtK(List.of(1, 2, 3), 5)).isCloseTo((1.0 + 0.5 + 1.0 / 3.0) / 3.0, within(1e-12));
        // 全部第 1 → 1.0
        assertThat(EvalMetrics.mrrAtK(List.of(1, 1, 1, 1), 5)).isEqualTo(1.0);
        // 第 5 名计入、第 6 名不计入
        assertThat(EvalMetrics.mrrAtK(List.of(5, 6), 5)).isCloseTo(0.1, within(1e-12));
        // 未命中（0）、负数、null 记 0
        assertThat(EvalMetrics.mrrAtK(Arrays.asList(0, -1, null), 5)).isZero();
        // 混合：1 名 + 未命中 → 0.5
        assertThat(EvalMetrics.mrrAtK(Arrays.asList(1, 0), 5)).isCloseTo(0.5, within(1e-12));
        // 空、k <= 0
        assertThat(EvalMetrics.mrrAtK(List.of(), 5)).isZero();
        assertThat(EvalMetrics.mrrAtK(null, 5)).isZero();
        assertThat(EvalMetrics.mrrAtK(List.of(1, 2), 0)).isZero();
        assertThat(EvalMetrics.mrrAtK(List.of(1, 2), -3)).isZero();
    }

    @Test
    void firstHitRankAndTopKHitAgree() {
        List<String> returned = List.of("SYN-LXFD-04-002", "SYN-LXFD-04-001", "SYN-LXFD-05-001");
        List<String> expected = List.of("SYN-LXFD-04-001", "SYN-LXFD-05-001");

        assertThat(EvalMetrics.firstHitRank(returned, expected)).isEqualTo(2);
        assertThat(EvalMetrics.topKHit(returned, expected, 3)).isTrue();
        assertThat(EvalMetrics.topKHit(returned, expected, 1)).isFalse();

        assertThat(EvalMetrics.firstHitRank(returned, List.of("SYN-LXFD-06-001"))).isZero();
        assertThat(EvalMetrics.firstHitRank(returned, List.of())).isZero();
        assertThat(EvalMetrics.firstHitRank(null, expected)).isZero();
        assertThat(EvalMetrics.topKHit(returned, List.of(), 3)).isFalse();
        assertThat(EvalMetrics.topKHit(returned, expected, 0)).isFalse();
        // 返回列表短于 k 不越界
        assertThat(EvalMetrics.topKHit(List.of("SYN-LXFD-04-001"), expected, 8)).isTrue();
        // 返回列表含 null 不抛异常
        assertThat(EvalMetrics.firstHitRank(Arrays.asList(null, "SYN-LXFD-05-001"), expected)).isEqualTo(2);
    }

    @Test
    void refusalAccuracyAndFalseRejectRate() {
        assertThat(EvalMetrics.refusalAccuracy(List.of())).isZero();
        assertThat(EvalMetrics.refusalAccuracy(null)).isZero();
        assertThat(EvalMetrics.refusalAccuracy(List.of(true, true, true))).isEqualTo(1.0);
        // 9/10 = 0.90 恰好达标；8/10 不达标
        List<Boolean> nineOfTen = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            nineOfTen.add(i < 9);
        }
        assertThat(EvalMetrics.refusalAccuracy(nineOfTen)).isCloseTo(0.90, within(1e-12));
        // null 视为未拒答
        assertThat(EvalMetrics.refusalAccuracy(Arrays.asList(true, null))).isCloseTo(0.5, within(1e-12));

        assertThat(EvalMetrics.falseRejectRate(List.of())).isZero();
        assertThat(EvalMetrics.falseRejectRate(null)).isZero();
        assertThat(EvalMetrics.falseRejectRate(List.of(false, false))).isZero();
        assertThat(EvalMetrics.falseRejectRate(List.of(true, true))).isEqualTo(1.0);
        // 8/40 = 0.20 恰好达标；9/40 = 0.225 不达标
        List<Boolean> eightOfForty = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            eightOfForty.add(i < 8);
        }
        assertThat(EvalMetrics.falseRejectRate(eightOfForty)).isCloseTo(0.20, within(1e-12));
        assertThat(EvalMetrics.falseRejectRate(eightOfForty) > EvalMetrics.FALSE_REJECT_MAX).isFalse();
    }

    // ------------------------------------------------------------------ 引用累计器

    @Test
    void citationStatsHandlesEmptyAndRecordsBothRates() {
        EvalMetrics.CitationStats stats = new EvalMetrics.CitationStats();
        assertThat(stats.total()).isZero();
        assertThat(stats.legalRate()).isZero();
        assertThat(stats.faithfulness()).isZero();

        // (合法, 忠实)：(true,true)、(false,true)、(true,false) → legal 2/3，faithful 2/3
        stats.record(true, true);
        stats.record(false, true);
        stats.record(true, false);
        assertThat(stats.total()).isEqualTo(3);
        assertThat(stats.legalCount()).isEqualTo(2);
        assertThat(stats.faithfulCount()).isEqualTo(2);
        assertThat(stats.legalRate()).isCloseTo(2.0 / 3.0, within(1e-12));
        assertThat(stats.faithfulness()).isCloseTo(2.0 / 3.0, within(1e-12));

        stats.reset();
        assertThat(stats.total()).isZero();
        assertThat(stats.legalRate()).isZero();
        assertThat(stats.faithfulness()).isZero();
    }

    @Test
    void citationStatsThreeConditionRecord() {
        EvalMetrics.CitationStats stats = new EvalMetrics.CitationStats();
        // 三条全过：合法 + 忠实
        stats.recordCitation(true, true, true);
        // 条款存在、版本一致但 quote 不是子串：不合法、不忠实
        stats.recordCitation(true, true, false);
        // 条款存在、quote 是子串但版本不一致：不合法，忠实仍记
        stats.recordCitation(true, false, true);
        // 条款不存在：不合法、不忠实（即使 quoteMatches 为 true 也无法回链）
        stats.recordCitation(false, false, true);

        assertThat(stats.total()).isEqualTo(4);
        assertThat(stats.legalCount()).isEqualTo(1);
        assertThat(stats.faithfulCount()).isEqualTo(2);
        assertThat(stats.legalRate()).isCloseTo(0.25, within(1e-12));
        assertThat(stats.faithfulness()).isCloseTo(0.50, within(1e-12));
    }

    // ------------------------------------------------------------------ 阈值判定

    private static EvalMetrics.Metrics passing() {
        // 边界值：全部恰好达标
        return new EvalMetrics.Metrics(0.85, 0.75, 0.95, 1.0, 0.90, 0.20, 40, 10, 20);
    }

    @Test
    void judgePassesAtExactBoundaries() {
        EvalMetrics.Verdict verdict = EvalMetrics.judge(passing());
        assertThat(verdict.passed()).isTrue();
        assertThat(verdict.failedChecks()).isEmpty();
        assertThat(verdict.checks()).hasSize(6);
        assertThat(verdict.checks()).extracting(EvalMetrics.MetricCheck::key).containsExactly(
                "top3Recall", "mrr5", "citationFaithfulness", "citationLegalRate", "refusalAccuracy", "falseRejectRate");
    }

    @Test
    void judgeFailsEachMetricWhenBelowTarget() {
        EvalMetrics.Metrics base = passing();

        EvalMetrics.Verdict top3 = EvalMetrics.judge(new EvalMetrics.Metrics(
                0.849, base.mrr5(), base.citationFaithfulness(), base.citationLegalRate(),
                base.refusalAccuracy(), base.falseRejectRate(), 40, 10, 20));
        assertThat(top3.passed()).isFalse();
        assertThat(top3.failedChecks()).extracting(EvalMetrics.MetricCheck::key).containsExactly("top3Recall");

        EvalMetrics.Verdict mrr = EvalMetrics.judge(new EvalMetrics.Metrics(
                0.85, 0.749, 0.95, 1.0, 0.90, 0.20, 40, 10, 20));
        assertThat(mrr.failedChecks()).extracting(EvalMetrics.MetricCheck::key).containsExactly("mrr5");

        EvalMetrics.Verdict faithful = EvalMetrics.judge(new EvalMetrics.Metrics(
                0.85, 0.75, 0.949, 1.0, 0.90, 0.20, 40, 10, 20));
        assertThat(faithful.failedChecks()).extracting(EvalMetrics.MetricCheck::key).containsExactly("citationFaithfulness");

        // 引用合法率硬门禁：19/20 = 0.95 不达标，必须 1.0
        EvalMetrics.Verdict legal = EvalMetrics.judge(new EvalMetrics.Metrics(
                0.85, 0.75, 0.95, 0.95, 0.90, 0.20, 40, 10, 20));
        assertThat(legal.passed()).isFalse();
        assertThat(legal.failedChecks()).extracting(EvalMetrics.MetricCheck::key).containsExactly("citationLegalRate");

        EvalMetrics.Verdict refusal = EvalMetrics.judge(new EvalMetrics.Metrics(
                0.85, 0.75, 0.95, 1.0, 0.899, 0.20, 40, 10, 20));
        assertThat(refusal.failedChecks()).extracting(EvalMetrics.MetricCheck::key).containsExactly("refusalAccuracy");

        EvalMetrics.Verdict falseReject = EvalMetrics.judge(new EvalMetrics.Metrics(
                0.85, 0.75, 0.95, 1.0, 0.90, 0.201, 40, 10, 20));
        assertThat(falseReject.failedChecks()).extracting(EvalMetrics.MetricCheck::key).containsExactly("falseRejectRate");
    }

    @Test
    void judgeIsConservativeWhenSampleCountIsInsufficient() {
        // 有依据样本 39 条（< 40）：即使全部指标满分，Top-3 / MRR@5 / 误拒率也判失败
        EvalMetrics.Verdict fewGrounded = EvalMetrics.judge(
                new EvalMetrics.Metrics(1.0, 1.0, 1.0, 1.0, 1.0, 0.0, 39, 10, 20));
        assertThat(fewGrounded.passed()).isFalse();
        assertThat(fewGrounded.failedChecks()).extracting(EvalMetrics.MetricCheck::key)
                .containsExactly("top3Recall", "mrr5", "falseRejectRate");
        assertThat(fewGrounded.failedChecks()).allSatisfy(c -> assertThat(c.detail()).contains("39/40"));

        // 库外样本 9 条（< 10）：拒答正确率判失败
        EvalMetrics.Verdict fewRefusal = EvalMetrics.judge(
                new EvalMetrics.Metrics(1.0, 1.0, 1.0, 1.0, 1.0, 0.0, 40, 9, 20));
        assertThat(fewRefusal.passed()).isFalse();
        assertThat(fewRefusal.failedChecks()).extracting(EvalMetrics.MetricCheck::key).containsExactly("refusalAccuracy");
        assertThat(fewRefusal.failedChecks().get(0).detail()).contains("9/10");

        // 没有任何引文：忠实度与合法率都不能算“100% 合法”，判失败
        EvalMetrics.Verdict noCitations = EvalMetrics.judge(
                new EvalMetrics.Metrics(1.0, 1.0, 0.0, 0.0, 1.0, 0.0, 40, 10, 0));
        assertThat(noCitations.passed()).isFalse();
        assertThat(noCitations.failedChecks()).extracting(EvalMetrics.MetricCheck::key)
                .containsExactly("citationFaithfulness", "citationLegalRate");
    }

    @Test
    void judgeRejectsNullMetricsAndSummaryIsReadable() {
        assertThatThrownBy(() -> EvalMetrics.judge(null)).isInstanceOf(IllegalArgumentException.class);

        assertThat(new EvalMetrics.Verdict(List.of()).passed()).isFalse();

        EvalMetrics.Verdict failed = EvalMetrics.judge(
                new EvalMetrics.Metrics(0.5, 0.5, 1.0, 1.0, 1.0, 0.0, 40, 10, 20));
        String summary = failed.summary();
        assertThat(summary).contains("Top-3 召回").contains("未通过").contains("MRR@5").contains("通过");
        assertThat(summary.split("\\R")).hasSize(6);
    }
}
