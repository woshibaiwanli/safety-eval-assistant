package com.sae.rule.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 导入单元格的“已去类型”值（由 infra 用 POI 读取后交给纯 Java 的行解析器）。
 *
 * <p>保留单元格类型是为了区分“Excel 日期单元格”与“文本日期”，以及“数值单元格”与“文本数字”。</p>
 */
public record RawCell(Kind kind, String text, BigDecimal number, LocalDate date) {

    public enum Kind {
        TEXT,
        NUMBER,
        DATE,
        BLANK
    }

    public static RawCell blank() {
        return new RawCell(Kind.BLANK, null, null, null);
    }

    public static RawCell text(String text) {
        return new RawCell(Kind.TEXT, text, null, null);
    }

    public static RawCell number(BigDecimal number) {
        return new RawCell(Kind.NUMBER, null, number, null);
    }

    public static RawCell date(LocalDate date) {
        return new RawCell(Kind.DATE, null, null, date);
    }

    public boolean isBlank() {
        return switch (kind) {
            case BLANK -> true;
            case TEXT -> text == null || text.isBlank();
            case NUMBER -> number == null;
            case DATE -> date == null;
        };
    }
}
