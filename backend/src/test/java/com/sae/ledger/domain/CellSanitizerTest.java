package com.sae.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * 公式注入防护单测（契约 §B3）：值以 {@code = + - @ \t \r} 开头前置 {@code '}，其余原样。
 */
class CellSanitizerTest {

    @Test
    void prefixesQuoteForDangerousLeadingCharacters() {
        assertThat(CellSanitizer.sanitize("=SUM(A1:B2)")).isEqualTo("'=SUM(A1:B2)");
        assertThat(CellSanitizer.sanitize("+1+cmd")).isEqualTo("'+1+cmd");
        assertThat(CellSanitizer.sanitize("-2+3")).isEqualTo("'-2+3");
        assertThat(CellSanitizer.sanitize("@cmd /c calc")).isEqualTo("'@cmd /c calc");
        assertThat(CellSanitizer.sanitize("\tpaste")).isEqualTo("'\tpaste");
        assertThat(CellSanitizer.sanitize("\r\nx")).isEqualTo("'\r\nx");
    }

    @Test
    void keepsNormalTextUnchanged() {
        assertThat(CellSanitizer.sanitize("2026-12-31 检查发现，机舱内灭火器共 2 具压力表超压"))
                .isEqualTo("2026-12-31 检查发现，机舱内灭火器共 2 具压力表超压");
        // 危险字符不在开头：原样返回
        assertThat(CellSanitizer.sanitize("扣分=2分")).isEqualTo("扣分=2分");
        assertThat(CellSanitizer.sanitize("R-FIRE-001")).isEqualTo("R-FIRE-001");
    }

    @Test
    void handlesNullEmptyAndWhitespace() {
        assertThat(CellSanitizer.sanitize(null)).isNull();
        assertThat(CellSanitizer.sanitize("")).isEmpty();
        assertThat(CellSanitizer.sanitize(" ")).isEqualTo(" ");
    }
}
