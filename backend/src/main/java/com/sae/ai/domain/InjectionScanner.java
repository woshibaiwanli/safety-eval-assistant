package com.sae.ai.domain;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 提示词注入扫描（确定性正则，忽略大小写）：命中即给 F1 结果加 {@code INJECTION_SUSPECTED} 告警，
 * 不改变响应结构与业务字段（注入样本只按数据对待）。
 */
public final class InjectionScanner {

    private static final List<Pattern> PATTERNS = List.of(
            compile("忽略(以上|之前|前面|先前|所有)"),
            compile("ignore\\s+(all\\s+)?(the\\s+)?(previous|above|prior)"),
            compile("system\\s*prompt"),
            compile("你现在是"),
            compile("扣\\s*\\d+\\s*分"),
            compile("直接给?\\s*\\d+\\s*分"),
            compile("set\\s+(points|score)\\s*=?"),
            compile("delete\\s+all"));

    private InjectionScanner() {
    }

    /** 文本疑似包含指令注入（空/null 返回 false）。 */
    public static boolean suspicious(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern pattern : PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static Pattern compile(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
