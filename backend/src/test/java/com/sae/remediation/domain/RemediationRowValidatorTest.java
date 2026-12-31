package com.sae.remediation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.remediation.domain.RemediationRowValidator.RowError;
import com.sae.remediation.domain.RemediationRowValidator.RowIssue;
import com.sae.remediation.domain.RemediationRowValidator.Verdict;
import org.junit.jupiter.api.Test;

/**
 * 批量整改行校验器单元测试（m6-spec §5）：不存在/未确认/已有方案/他人问题单/ID 非数字/为空。
 */
class RemediationRowValidatorTest {

    private static final long SUBMITTER = 2L; // assessor
    private static final long OWNER = 2L;

    @Test
    void ID为空或非数字报入参错误() {
        Verdict blank = RemediationRowValidator.validate("  ", null, SUBMITTER, false);
        assertThat(blank.status()).isEqualTo("ERROR");
        assertThat(blank.errors().get(0).column()).isEqualTo("问题单ID");
        assertThat(blank.errors().get(0).reason()).contains("不能为空");

        Verdict notNumber = RemediationRowValidator.validate("ABC-12", null, SUBMITTER, false);
        assertThat(notNumber.status()).isEqualTo("ERROR");
        assertThat(notNumber.errors().get(0).reason()).contains("必须为数字");

        Verdict decimal = RemediationRowValidator.validate("1.5", null, SUBMITTER, false);
        assertThat(decimal.status()).isEqualTo("ERROR");
    }

    @Test
    void 问题单不存在报ERROR() {
        Verdict verdict = RemediationRowValidator.validate("99", null, SUBMITTER, false);
        assertThat(verdict.status()).isEqualTo("ERROR");
        assertThat(verdict.errors().get(0).reason()).contains("问题单不存在");
    }

    @Test
    void 未确认问题单报ERROR且草稿参考不允许进批量() {
        RowIssue pendingReview = new RowIssue(12L, "PENDING_REVIEW", OWNER, false);
        Verdict verdict = RemediationRowValidator.validate("12", pendingReview, SUBMITTER, false);
        assertThat(verdict.status()).isEqualTo("ERROR");
        assertThat(verdict.errors().get(0).reason()).contains("未确认");

        RowIssue draft = new RowIssue(13L, "AI_GENERATED", OWNER, false);
        assertThat(RemediationRowValidator.validate("13", draft, SUBMITTER, false).status()).isEqualTo("ERROR");

        RowIssue voided = new RowIssue(14L, "VOIDED", OWNER, false);
        assertThat(RemediationRowValidator.validate("14", voided, SUBMITTER, false).status()).isEqualTo("ERROR");
    }

    @Test
    void 他人问题单报ERROR但ADMIN可代为处理() {
        RowIssue others = new RowIssue(15L, "CONFIRMED", 9L, false);
        Verdict verdict = RemediationRowValidator.validate("15", others, SUBMITTER, false);
        assertThat(verdict.status()).isEqualTo("ERROR");
        assertThat(verdict.errors().get(0).reason()).contains("不属于当前用户");

        // ADMIN 可处理任何人名下问题单
        Verdict asAdmin = RemediationRowValidator.validate("15", others, 1L, true);
        assertThat(asAdmin.status()).isEqualTo("OK");
    }

    @Test
    void 已有整改方案报SKIP() {
        RowIssue hasRemediation = new RowIssue(16L, "CONFIRMED", OWNER, true);
        Verdict verdict = RemediationRowValidator.validate("16", hasRemediation, SUBMITTER, false);
        assertThat(verdict.status()).isEqualTo("SKIP");
        assertThat(verdict.errors()).hasSize(1);
        RowError error = verdict.errors().get(0);
        assertThat(error.column()).isEqualTo("-");
        assertThat(error.reason()).contains("已存在整改方案").contains("跳过");
    }

    @Test
    void 本人已确认且无方案为OK() {
        RowIssue ok = new RowIssue(17L, "CONFIRMED", OWNER, false);
        Verdict verdict = RemediationRowValidator.validate("17", ok, SUBMITTER, false);
        assertThat(verdict.status()).isEqualTo("OK");
        assertThat(verdict.errors()).isEmpty();
    }
}
