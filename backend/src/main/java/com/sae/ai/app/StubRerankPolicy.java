package com.sae.ai.app;

import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankItem;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F1Source;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * STUB 模式的 F1 重排确定性策略（无模型调用、无随机）：按候选的 keywordHitCount / rrfRank / matchedTerms
 * 给出 STRONG / WEAK / NONE 与 HIGH / MEDIUM / LOW。
 *
 * <p>放在 {@code ai.app} 而不是 {@code ai.domain}：本策略入参/出参是 {@code com.sae.ai.api} 契约类型，
 * 而 ArchUnit 规则 {@code domainIsFrameworkFree} 要求 domain 只依赖 JDK 与 {@code ..domain..}。
 * 本类仍是纯 Java（无 Spring/IO/随机），可独立单测。</p>
 */
public final class StubRerankPolicy {

    public static final String PROMPT_KEY = "f1-match";
    public static final String PROMPT_VERSION = "f1-match@v1";
    public static final String MODEL_ID = "stub-chat-v0";
    private static final int REASON_MAX_CHARS = 120;

    /** 输入 {@link F1RerankCommand}，输出 succeeded=true 的 {@link F1RerankResult}（items 顺序与候选一致）。 */
    public F1RerankResult rerank(F1RerankCommand command) {
        List<F1Source> candidates = command == null || command.candidates() == null ? List.of() : command.candidates();
        List<F1RerankItem> items = new ArrayList<>(candidates.size());
        boolean anyHigh = false;
        int strongCount = 0;
        for (F1Source candidate : candidates) {
            int hits = candidate.keywordHitCount();
            List<String> terms = candidate.matchedTerms() == null ? List.of() : candidate.matchedTerms();
            boolean exact = containsClauseNo(candidate.clauseNo(), terms);

            String relevance;
            if (hits >= 2 || exact || (hits == 1 && candidate.rrfRank() <= 3)) {
                relevance = "STRONG";
            } else if (hits == 1) {
                relevance = "WEAK";
            } else {
                relevance = "NONE";
            }

            String confidence;
            if ("STRONG".equals(relevance) && (hits >= 2 || exact)) {
                confidence = "HIGH";
            } else if ("STRONG".equals(relevance)) {
                confidence = "MEDIUM";
            } else {
                confidence = "LOW";
            }

            String reason;
            if (hits > 0) {
                String joined = terms.isEmpty() ? "与问题关键词相近" : String.join("、", terms);
                reason = truncate("命中关键词：" + joined, REASON_MAX_CHARS);
            } else {
                reason = "仅语义相近，缺少关键词支撑";
            }

            if ("HIGH".equals(confidence)) {
                anyHigh = true;
            }
            if ("STRONG".equals(relevance)) {
                strongCount++;
            }
            items.add(new F1RerankItem(candidate.clauseId(), relevance, confidence, reason));
        }

        String overallConfidence;
        if (anyHigh || strongCount >= 2) {
            overallConfidence = "HIGH";
        } else if (strongCount > 0) {
            overallConfidence = "MEDIUM";
        } else {
            overallConfidence = "LOW";
        }

        return new F1RerankResult(true, null, PROMPT_KEY, PROMPT_VERSION, MODEL_ID, List.copyOf(items),
                overallConfidence, List.of(), null, 0, 0, 0L, false);
    }

    /** matchedTerms 中是否有与 clauseNo 忽略大小写相等（或去掉连字符后相等）的项。 */
    private static boolean containsClauseNo(String clauseNo, List<String> terms) {
        if (clauseNo == null || clauseNo.isBlank() || terms.isEmpty()) {
            return false;
        }
        String no = clauseNo.trim();
        String noStripped = stripHyphens(no);
        for (String term : terms) {
            if (term == null || term.isBlank()) {
                continue;
            }
            String t = term.trim();
            if (t.equalsIgnoreCase(no) || stripHyphens(t).equalsIgnoreCase(noStripped)) {
                return true;
            }
        }
        return false;
    }

    private static String stripHyphens(String value) {
        return value.replace("-", "").toLowerCase(Locale.ROOT);
    }

    private static String truncate(String value, int maxChars) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }
}
