package com.sae.rule.domain;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

/** 规则日期解析（纯 Java）：ISO {@code yyyy-MM-dd} 优先，兼容 {@code yyyy/M/d} 与 {@code yyyy-M-d}。 */
public final class RuleDates {

    private static final DateTimeFormatter SLASH = DateTimeFormatter.ofPattern("uuuu/M/d")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DASH = DateTimeFormatter.ofPattern("uuuu-M-d")
            .withResolverStyle(ResolverStyle.STRICT);

    private RuleDates() {
    }

    /** 解析日期字符串；空/非法一律抛 {@link DateTimeParseException}（由调用方翻译为中文错误）。 */
    public static LocalDate parse(String text) {
        if (text == null || text.trim().isEmpty()) {
            throw new DateTimeParseException("日期为空", text == null ? "" : text, 0);
        }
        String value = text.trim();
        try {
            return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException ignored) {
            // 尝试 yyyy/M/d
        }
        try {
            return LocalDate.parse(value, SLASH);
        } catch (DateTimeParseException ignored) {
            // 继续尝试 yyyy-M-d
        }
        return LocalDate.parse(value, DASH);
    }
}
