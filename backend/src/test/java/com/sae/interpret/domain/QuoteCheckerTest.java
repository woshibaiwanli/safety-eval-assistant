package com.sae.interpret.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * F2 引用校验器单测（m4-spec §7）：quote 子串判定、空白归一化、违规丢弃。
 */
class QuoteCheckerTest {

    private static final String CLAUSE_TEXT =
            "每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器，并固定在便于取用的位置。"
                    + "场站应明确灭火器的检查周期。";

    @Test
    void exactSentenceIsValid() {
        assertThat(QuoteChecker.isValid("每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器", CLAUSE_TEXT)).isTrue();
        assertThat(QuoteChecker.isValid("场站应明确灭火器的检查周期", CLAUSE_TEXT)).isTrue();
        assertThat(QuoteChecker.isValid(CLAUSE_TEXT, CLAUSE_TEXT)).isTrue();
    }

    @Test
    void whitespaceNormalizationStillMatches() {
        // 引用里多了空白（换行/空格/全角空格）→ 归一化后仍算子串
        assertThat(QuoteChecker.isValid("每台风力发电机组的机舱内应配置\n 不少于两具 手提式干粉灭火器", CLAUSE_TEXT)).isTrue();
        assertThat(QuoteChecker.isValid("每台风力发电机组的机舱内应配置\u3000不少于两具手提式干粉灭火器", CLAUSE_TEXT)).isTrue();
    }

    @Test
    void rewrittenOrPaddedQuoteIsInvalid() {
        assertThat(QuoteChecker.isValid("机舱内应配置三具手提式干粉灭火器", CLAUSE_TEXT)).isFalse();
        assertThat(QuoteChecker.isValid("灭火器，应固定在便于取用的位置", CLAUSE_TEXT)).isFalse();
        assertThat(QuoteChecker.isValid("灭火器,并固定在便于取用的位置", CLAUSE_TEXT)).isFalse();
        assertThat(QuoteChecker.isValid("标准另有规定外", CLAUSE_TEXT)).isFalse();
    }

    @Test
    void blankOrNullQuoteIsInvalid() {
        assertThat(QuoteChecker.isValid("", CLAUSE_TEXT)).isFalse();
        assertThat(QuoteChecker.isValid("   ", CLAUSE_TEXT)).isFalse();
        assertThat(QuoteChecker.isValid(null, CLAUSE_TEXT)).isFalse();
        assertThat(QuoteChecker.isValid("灭火器", null)).isFalse();
    }

    @Test
    void validQuotesFilterDropsInvalidAndKeepsOrder() {
        List<String> result = QuoteChecker.validQuotes(
                List.of("每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器",
                        "机舱内应配置五具灭火器（编造）",
                        "场站应明确灭火器的检查周期"),
                CLAUSE_TEXT);
        assertThat(result).containsExactly(
                "每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器",
                "场站应明确灭火器的检查周期");

        assertThat(QuoteChecker.validQuotes(null, CLAUSE_TEXT)).isEmpty();
        assertThat(QuoteChecker.validQuotes(List.of("不在这段话里"), "别的原文")).isEmpty();
    }
}
