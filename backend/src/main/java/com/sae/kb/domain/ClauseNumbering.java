package com.sae.kb.domain;

import java.util.regex.Pattern;

/**
 * 条款号的层级与路径推算（解析落库时写 clause_level / clause_path）。
 *
 * <ul>
 *   <li>“第X条” → 层级 1，路径 = 条款号本身；</li>
 *   <li>“5.2.1” 形式 → 层级 = min(3, 段数)，路径 = 逐级拼接 “5/5.2/5.2.1”。</li>
 * </ul>
 */
public final class ClauseNumbering {

    private static final Pattern NUMBERED = Pattern.compile("^\\d+(?:\\.\\d+){1,3}$");

    private ClauseNumbering() {
    }

    public static int levelOf(String clauseNo) {
        if (clauseNo == null) {
            return 1;
        }
        String trimmed = clauseNo.trim();
        if (!NUMBERED.matcher(trimmed).matches()) {
            return 1;
        }
        int segments = 1;
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) == '.') {
                segments++;
            }
        }
        return Math.min(3, segments);
    }

    public static String pathOf(String clauseNo) {
        if (clauseNo == null) {
            return "";
        }
        String trimmed = clauseNo.trim();
        if (!NUMBERED.matcher(trimmed).matches()) {
            return trimmed;
        }
        String[] parts = trimmed.split("\\.");
        StringBuilder path = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                path.append('/');
            }
            for (int j = 0; j <= i; j++) {
                if (j > 0) {
                    path.append('.');
                }
                path.append(parts[j]);
            }
        }
        return path.toString();
    }
}
