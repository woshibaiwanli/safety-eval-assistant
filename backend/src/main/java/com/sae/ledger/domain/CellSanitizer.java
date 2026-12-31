package com.sae.ledger.domain;

/**
 * xlsx 单元格公式注入防护（纯 Java，无框架依赖）。
 *
 * <p>台账导出中的文本字段（规范描述、条款号、规则编码等）来自用户输入/AI 生成，可能被构造为
 * Excel 公式（如 {@code =SUM(A1)}、{@code @cmd /c calc}）。Excel/WPS 打开时会按公式求值，存在
 * CSV/公式注入风险。防护方式：值以 {@code = + - @ \t \r} 开头时在前面拼接单引号 {@code '}，
 * Excel 会将带前缀的单元格按纯文本展示。</p>
 *
 * <p>仅对文本单元格生效；数值列（扣分等）写为数值单元格，不经过本类。</p>
 */
public final class CellSanitizer {

    /** 视为公式/命令注入前缀的字符集合。 */
    private static final String DANGEROUS_PREFIXES = "=+-@\t\r";

    private CellSanitizer() {
    }

    /**
     * 返回安全的单元格文本：以危险字符开头时前置 {@code '}，其余原样返回；null 返回 null。
     */
    public static String sanitize(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        if (DANGEROUS_PREFIXES.indexOf(value.charAt(0)) >= 0) {
            return "'" + value;
        }
        return value;
    }
}
