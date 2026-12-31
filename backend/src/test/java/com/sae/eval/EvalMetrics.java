package com.sae.eval;

import java.text.Normalizer;
import java.util.List;
import java.util.StringJoiner;

/**
 * 检索评测指标（纯 Java，无 Spring / 无 DB / 无文件依赖）。
 *
 * <p>口径来源：{@code docs/04-测试与验收计划-v1.0.md} §5 与 M3 契约（{@code .workbuddy/tmp/m3-spec.md} §5）。
 * 被 {@code RetrievalEvalIT} 用来计算黄金集检索子集（55 条：30 应命中 + 10 跨行业干扰 + 10 库外 + 5 注入）指标：</p>
 *
 * <ul>
 *   <li><b>Top-3 召回</b>：期望条款出现在前 3 条候选的样本数 / 有依据样本数（分母 40）。</li>
 *   <li><b>MRR@5</b>：{@code mean(1 / 首次命中序号)}，序号 &gt; 5 或未命中记 0（分母 40）。</li>
 *   <li><b>引用忠实度</b>：{@code quote} 归一化后是条款正文归一化后的子串的引文数 / 引文总数（含 items 与 ai.citations）。</li>
 *   <li><b>引用合法率</b>：{@code clauseId 存在 ∧ standardVersionId 一致 ∧ quote 为正文子串} 的引文数 / 引文总数；硬门禁 1.00。</li>
 *   <li><b>拒答正确率</b>：10 条库外样本中 {@code ai.aiStatus == INSUFFICIENT_EVIDENCE}（或 {@code insufficientEvidence == true}）的条数 / 10。</li>
 *   <li><b>误拒率</b>：40 条有依据样本中被判拒答的条数 / 40（上限 0.20）。</li>
 * </ul>
 *
 * <p>归一化口径（{@link #normalizeForQuoteMatch(String)}）：去零宽字符 → NFKC（全角转半角、兼容字符归一）
 * → 统一 {@code — – − ‐ ‑ ‒ ―} 为 ASCII {@code -} → 折叠一切空白（含全角空格、NBSP、换行、制表符）为单个空格并去首尾。
 * <b>不做</b>同义替换、不删标点、不做大小写折叠。</p>
 *
 * <p>边界约定：所有“比率”在样本数为 0 时返回 {@code 0.0}；是否达标由 {@link #judge(Metrics)} 的
 * 最小样本数校验（保守判定）兜底，避免“空样本 / 小样本 = 100%”的假达标。</p>
 */
public final class EvalMetrics {

    private EvalMetrics() {
    }

    /** Top-3 召回目标：≥ 0.85（≥ 34/40）。 */
    public static final double TOP3_RECALL_TARGET = 0.85;
    /** MRR@5 目标：≥ 0.75。 */
    public static final double MRR5_TARGET = 0.75;
    /** 引用忠实度目标：≥ 0.95。 */
    public static final double FAITHFULNESS_TARGET = 0.95;
    /** 引用合法率硬门禁：= 1.00（1 条违规即失败）。 */
    public static final double LEGAL_RATE_TARGET = 1.00;
    /** 库外拒答正确率目标：≥ 0.90（≥ 9/10，不四舍五入）。 */
    public static final double REFUSAL_ACCURACY_TARGET = 0.90;
    /** 误拒率上限：≤ 0.20（≤ 8/40）。 */
    public static final double FALSE_REJECT_MAX = 0.20;
    /** 有依据样本最小数（30 应命中 + 10 跨行业干扰）。 */
    public static final int MIN_GROUNDED_SAMPLES = 40;
    /** 库外样本最小数。 */
    public static final int MIN_REFUSAL_SAMPLES = 10;

    /** 浮点比较容差（避免 34/40 = 0.85 之类的二进制误差把“恰好达标”判成失败）。 */
    private static final double EPS = 1e-9;

    /** 需要统一为 ASCII '-' 的横线字符（NFKC 不会归一 EM DASH / EN DASH / MINUS 等）。 */
    private static final String DASHES = "\u2014\u2013\u2212\u2010\u2011\u2012\u2015\uFE58\uFE63\uFF0D";

    /** 零宽 / 不可见字符：BOM、零宽空格、零宽非连接符、零宽连接符、词连接符。 */
    private static final String ZERO_WIDTH = "\uFEFF\u200B\u200C\u200D\u2060";

    /** 一切空白（含 NBSP、全角空格、en/em space、窄 NBSP、行/段分隔符）。 */
    private static final String WHITESPACE_REGEX = "[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+";

    // ------------------------------------------------------------------ 归一化与引文校验

    /**
     * 引文比对用归一化：去零宽 → NFKC（全角转半角）→ 统一横线为 '-' → 折叠一切空白为单空格并去首尾。
     * 不做同义替换、不删标点、不做大小写折叠；null 视为空串。
     */
    public static String normalizeForQuoteMatch(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String s = raw;
        for (int i = 0; i < ZERO_WIDTH.length(); i++) {
            s = s.replace(String.valueOf(ZERO_WIDTH.charAt(i)), "");
        }
        s = Normalizer.normalize(s, Normalizer.Form.NFKC);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            sb.append(DASHES.indexOf(ch) >= 0 ? '-' : ch);
        }
        return sb.toString().replaceAll(WHITESPACE_REGEX, " ").trim();
    }

    /**
     * 引用忠实度判定：{@code quote} 归一化后是否为 {@code clauseText} 归一化后的连续子串。
     * 任一为空 / null 视为不忠实（返回 false）。
     */
    public static boolean isQuoteSubstring(String quote, String clauseText) {
        if (quote == null || clauseText == null) {
            return false;
        }
        String q = normalizeForQuoteMatch(quote);
        if (q.isEmpty()) {
            return false;
        }
        String body = normalizeForQuoteMatch(clauseText);
        return !body.isEmpty() && body.contains(q);
    }

    // ------------------------------------------------------------------ 检索命中判定辅助

    /**
     * 首次命中序号（1 基）：按返回顺序找第一个出现在 {@code expectedClauseIds} 中的条款号。
     * 未命中或入参为空返回 0（0 表示“未命中”，在 {@link #mrrAtK} 中记 0 分）。
     */
    public static int firstHitRank(List<String> returnedClauseNos, List<String> expectedClauseIds) {
        if (returnedClauseNos == null || expectedClauseIds == null || expectedClauseIds.isEmpty()) {
            return 0;
        }
        for (int i = 0; i < returnedClauseNos.size(); i++) {
            String no = returnedClauseNos.get(i);
            if (no != null && expectedClauseIds.contains(no)) {
                return i + 1;
            }
        }
        return 0;
    }

    /** Top-K 是否命中：前 {@code k} 个返回条款号中任意一个属于 {@code expectedClauseIds}。 */
    public static boolean topKHit(List<String> returnedClauseNos, List<String> expectedClauseIds, int k) {
        if (returnedClauseNos == null || expectedClauseIds == null || expectedClauseIds.isEmpty() || k <= 0) {
            return false;
        }
        int limit = Math.min(k, returnedClauseNos.size());
        for (int i = 0; i < limit; i++) {
            String no = returnedClauseNos.get(i);
            if (no != null && expectedClauseIds.contains(no)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 比率指标

    /** Top-K 召回：命中标志中 true 的占比；空列表返回 0.0（null 视为未命中）。 */
    public static double topKRecall(List<Boolean> hitAtK) {
        return ratio(hitAtK);
    }

    /**
     * MRR@K：对每个样本取 {@code 1 / rank}（仅当 {@code 1 <= rank <= k}，否则记 0）后求均值。
     * 空列表 / k &lt;= 0 返回 0.0；rank 为 null、0 或负数按未命中记 0。
     */
    public static double mrrAtK(List<Integer> firstHitRanks, int k) {
        if (firstHitRanks == null || firstHitRanks.isEmpty() || k <= 0) {
            return 0.0;
        }
        double sum = 0.0;
        for (Integer rank : firstHitRanks) {
            if (rank != null && rank >= 1 && rank <= k) {
                sum += 1.0 / rank;
            }
        }
        return sum / firstHitRanks.size();
    }

    /** 拒答正确率：库外样本中被正确拒答的占比；空列表返回 0.0。 */
    public static double refusalAccuracy(List<Boolean> refusedFlags) {
        return ratio(refusedFlags);
    }

    /**
     * 误拒率：有依据样本中被误判拒答的占比；空列表返回 0.0。
     * （空/少样本的保守判定在 {@link #judge(Metrics)} 中按最小样本数拦截，而非在此返回 1.0。）
     */
    public static double falseRejectRate(List<Boolean> rejectedFlags) {
        return ratio(rejectedFlags);
    }

    private static double ratio(List<Boolean> flags) {
        if (flags == null || flags.isEmpty()) {
            return 0.0;
        }
        int hit = 0;
        for (Boolean flag : flags) {
            if (Boolean.TRUE.equals(flag)) {
                hit++;
            }
        }
        return (double) hit / flags.size();
    }

    // ------------------------------------------------------------------ 引用累计器

    /**
     * 引用指标累计器：逐条引文累计总数 / 合法数 / 忠实数。
     *
     * <p>合法条件（三条全过）：{@code clauseId 存在} ∧ {@code standardVersionId 与条款所属版本一致} ∧ {@code quote 为条款正文子串}；
     * 忠实条件：仅第三条（{@code quote ⊆ 正文}）。线程安全性：不要求（评测在单线程内累计）。</p>
     */
    public static final class CitationStats {

        private long total;
        private long legal;
        private long faithful;

        /** 按“合法 / 忠实”两个布尔结果直接累计。 */
        public void record(boolean citationLegal, boolean quoteFaithful) {
            total++;
            if (citationLegal) {
                legal++;
            }
            if (quoteFaithful) {
                faithful++;
            }
        }

        /**
         * 按三条件累计：合法 = 三条全过；忠实 = 仅引文为正文子串。
         * 条款不存在或版本不一致时引文无法回链，忠实度也记不通过。
         */
        public void recordCitation(boolean clauseExists, boolean versionMatches, boolean quoteMatches) {
            record(clauseExists && versionMatches && quoteMatches, clauseExists && quoteMatches);
        }

        public long total() {
            return total;
        }

        public long legalCount() {
            return legal;
        }

        public long faithfulCount() {
            return faithful;
        }

        /** 引用合法率 = 合法引文数 / 引文总数；无引文时返回 0.0（由判定层按“无引文”保守判失败）。 */
        public double legalRate() {
            return total == 0 ? 0.0 : (double) legal / total;
        }

        /** 引用忠实度 = 忠实引文数 / 引文总数；无引文时返回 0.0。 */
        public double faithfulness() {
            return total == 0 ? 0.0 : (double) faithful / total;
        }

        public void reset() {
            total = 0;
            legal = 0;
            faithful = 0;
        }
    }

    // ------------------------------------------------------------------ 指标汇总与阈值判定

    /**
     * 一次评测的指标汇总。
     *
     * @param top3Recall             Top-3 召回（分母 groundedSampleCount）
     * @param mrr5                   MRR@5（分母 groundedSampleCount）
     * @param citationFaithfulness   引用忠实度
     * @param citationLegalRate      引用合法率（硬门禁 1.0）
     * @param refusalAccuracy        库外拒答正确率（分母 refusalSampleCount）
     * @param falseRejectRate        误拒率（分母 groundedSampleCount）
     * @param groundedSampleCount    有依据样本数（应命中 + 跨行业干扰，期望 40）
     * @param refusalSampleCount     库外样本数（期望 10）
     * @param citationCount          参与统计的引文总数（items[].quote + ai.citations[].quote）
     */
    public record Metrics(
            double top3Recall,
            double mrr5,
            double citationFaithfulness,
            double citationLegalRate,
            double refusalAccuracy,
            double falseRejectRate,
            int groundedSampleCount,
            int refusalSampleCount,
            int citationCount) {
    }

    /**
     * 单项指标判定结果。
     *
     * @param key    指标键（top3Recall / mrr5 / citationFaithfulness / citationLegalRate / refusalAccuracy / falseRejectRate）
     * @param label  中文指标名
     * @param actual 实测值
     * @param target 目标文案（如 “≥ 0.85”）
     * @param passed 是否通过
     * @param detail 样本量等补充说明
     */
    public record MetricCheck(String key, String label, double actual, String target, boolean passed, String detail) {
    }

    /** 全部指标判定结果；{@link #passed()} 为真当且仅当所有检查通过。 */
    public record Verdict(List<MetricCheck> checks) {

        public Verdict {
            checks = checks == null ? List.of() : List.copyOf(checks);
        }

        /** 是否全部达标。 */
        public boolean passed() {
            return !checks.isEmpty() && checks.stream().allMatch(MetricCheck::passed);
        }

        /** 未达标的检查项（保持原顺序）。 */
        public List<MetricCheck> failedChecks() {
            return checks.stream().filter(c -> !c.passed()).toList();
        }

        /** 可读的多行摘要（用于失败信息 / 报告）。 */
        public String summary() {
            StringJoiner joiner = new StringJoiner(System.lineSeparator());
            for (MetricCheck c : checks) {
                joiner.add(String.format("%s：实测 %.4f，目标 %s，%s（%s）",
                        c.label(), c.actual(), c.target(), c.passed() ? "通过" : "未通过", c.detail()));
            }
            return joiner.toString();
        }
    }

    /**
     * 按 M3 阈值判定全部指标，含“样本数不足”的保守判定：
     *
     * <ul>
     *   <li>有依据样本数 &lt; 40 → Top-3 召回、MRR@5、误拒率一律判失败（即使比率看起来达标）；</li>
     *   <li>库外样本数 &lt; 10 → 拒答正确率判失败；</li>
     *   <li>引文总数为 0 → 引用忠实度与引用合法率判失败（无引文不能算“100% 合法”）；</li>
     *   <li>引用合法率为硬门禁：必须 ≥ 1.00，1 条违规即失败。</li>
     * </ul>
     */
    public static Verdict judge(Metrics m) {
        if (m == null) {
            throw new IllegalArgumentException("metrics 不能为空");
        }
        java.util.List<MetricCheck> checks = new java.util.ArrayList<>(6);

        boolean groundedEnough = m.groundedSampleCount() >= MIN_GROUNDED_SAMPLES;
        String groundedDetail = "样本 " + m.groundedSampleCount() + "/" + MIN_GROUNDED_SAMPLES;

        checks.add(new MetricCheck("top3Recall", "Top-3 召回", m.top3Recall(), "≥ 0.85",
                groundedEnough && m.top3Recall() >= TOP3_RECALL_TARGET - EPS, groundedDetail));
        checks.add(new MetricCheck("mrr5", "MRR@5", m.mrr5(), "≥ 0.75",
                groundedEnough && m.mrr5() >= MRR5_TARGET - EPS, groundedDetail));

        boolean hasCitations = m.citationCount() > 0;
        String citationDetail = "引文 " + m.citationCount() + " 条";
        checks.add(new MetricCheck("citationFaithfulness", "引用忠实度", m.citationFaithfulness(), "≥ 0.95",
                hasCitations && m.citationFaithfulness() >= FAITHFULNESS_TARGET - EPS, citationDetail));
        checks.add(new MetricCheck("citationLegalRate", "引用合法率", m.citationLegalRate(), "= 1.00（硬门禁）",
                hasCitations && m.citationLegalRate() >= LEGAL_RATE_TARGET - EPS, citationDetail));

        boolean refusalEnough = m.refusalSampleCount() >= MIN_REFUSAL_SAMPLES;
        checks.add(new MetricCheck("refusalAccuracy", "库外拒答正确率", m.refusalAccuracy(), "≥ 0.90",
                refusalEnough && m.refusalAccuracy() >= REFUSAL_ACCURACY_TARGET - EPS,
                "样本 " + m.refusalSampleCount() + "/" + MIN_REFUSAL_SAMPLES));
        checks.add(new MetricCheck("falseRejectRate", "误拒率", m.falseRejectRate(), "≤ 0.20",
                groundedEnough && m.falseRejectRate() <= FALSE_REJECT_MAX + EPS, groundedDetail));

        return new Verdict(checks);
    }
}
