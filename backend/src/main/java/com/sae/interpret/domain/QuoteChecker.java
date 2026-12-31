package com.sae.interpret.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * F2 解读引用校验器（纯 Java，无 Spring/Jackson）：quote 去所有空白（\s+ → ""）后必须为条款原文
 * 同样归一化后的连续子串；违规引用丢弃（该点不计），全部 ORIGINAL 点违规 → 整条走未生成分支。
 */
public final class QuoteChecker {

    private QuoteChecker() {
    }

    /** 空白归一化：去掉所有空白字符（含全角空格前的 \s 覆盖半角；\s 不含全角空格，单独处理）。 */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == '\u3000') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** quote 是否为 clauseText 空白归一化后的连续子串（quote 归一化后为空 → 无效）。 */
    public static boolean isValid(String quote, String clauseText) {
        String normalizedQuote = normalize(quote);
        if (normalizedQuote.isEmpty()) {
            return false;
        }
        return normalize(clauseText).contains(normalizedQuote);
    }

    /** 批量过滤：只保留有效 quote（顺序不变；违规丢弃）。 */
    public static List<String> validQuotes(List<String> quotes, String clauseText) {
        List<String> result = new ArrayList<>();
        if (quotes == null) {
            return result;
        }
        for (String quote : quotes) {
            if (isValid(quote, clauseText)) {
                result.add(quote);
            }
        }
        return result;
    }
}
