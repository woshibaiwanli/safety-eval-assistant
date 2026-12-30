package com.sae.rule.domain;

import java.util.Locale;
import java.util.Optional;

/** 计算方式（落库 CHECK：FIXED/RANGE/STEP）。导入/表单同时接受枚举码与中文。 */
public enum CalcMode {

    FIXED("固定分"),
    RANGE("区间分"),
    STEP("阶梯分");

    private final String label;

    CalcMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 枚举码（大小写不敏感）或中文名 → 枚举；无法识别返回 empty。 */
    public static Optional<CalcMode> fromText(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        for (CalcMode value : values()) {
            if (value.name().equals(text.toUpperCase(Locale.ROOT)) || value.label.equals(text)) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }
}
