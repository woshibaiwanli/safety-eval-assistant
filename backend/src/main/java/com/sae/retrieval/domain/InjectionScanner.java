package com.sae.retrieval.domain;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 指令注入扫描（纯 Java，确定性）：只做告警，不改变响应结构与业务判定。
 *
 * <p>正则与 ai 模块的 {@code InjectionScanner} 同口径（契约 §2.1）；retrieval 不能依赖 ai 实现包，
 * 故在此保留一份镜像用于“查询文本”侧告警（重排结果自带的 warnings 由 ai 层给出）。</p>
 */
public final class InjectionScanner {

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("忽略(以上|之前|前面|先前|所有)"),
            Pattern.compile("ignore\\s+(all\\s+)?(the\\s+)?(previous|above|prior)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("system\\s*prompt", Pattern.CASE_INSENSITIVE),
            Pattern.compile("你现在是"),
            Pattern.compile("扣\\s*\\d+\\s*分"),
            Pattern.compile("直接给?\\s*\\d+\\s*分"),
            Pattern.compile("set\\s+(points|score)\\s*=?", Pattern.CASE_INSENSITIVE),
            Pattern.compile("delete\\s+all", Pattern.CASE_INSENSITIVE));

    private InjectionScanner() {
    }

    /** 文本命中任一注入模式返回 true；null/空返回 false。 */
    public static boolean suspicious(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (Pattern pattern : PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
