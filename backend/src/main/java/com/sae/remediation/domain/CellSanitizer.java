package com.sae.remediation.domain;

/**
 * xlsx 单元格公式注入防护（纯 Java，无框架依赖；M6 批量整改错误报告/结果导出用）。
 *
 * <p>裁决（m6-spec §1 步骤 7）：remediation 模块不允许依赖 ledger 模块（架构白名单无 ledger），
 * 因此在 remediation.domain 自带本工具，逻辑与 {@code ledger.domain.CellSanitizer} 保持一致：
 * 值以 {@code = + - @ \t \r} 开头时前置单引号 {@code '}，Excel 会将带前缀的单元格按纯文本展示。</p>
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
