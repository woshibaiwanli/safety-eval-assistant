package com.sae.rule.domain;

import java.util.Locale;
import java.util.Optional;

/** 规则等级（落库 CHECK：GENERAL/SERIOUS/CRITICAL）。导入/表单同时接受枚举码与中文。 */
public enum RuleLevel {

    GENERAL("一般"),
    SERIOUS("严重"),
    CRITICAL("重大");

    private final String label;

    RuleLevel(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 枚举码（大小写不敏感）或中文名 → 枚举；无法识别返回 empty。 */
    public static Optional<RuleLevel> fromText(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        for (RuleLevel value : values()) {
            if (value.name().equals(text.toUpperCase(Locale.ROOT)) || value.label.equals(text)) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }
}
