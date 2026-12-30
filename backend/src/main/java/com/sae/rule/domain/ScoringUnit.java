package com.sae.rule.domain;

import java.util.Locale;
import java.util.Optional;

/** 计分单位（落库 CHECK：PER_ITEM/PER_PLACE/PER_POINT/PER_TIME/PER_PERSON）。导入/表单同时接受枚举码与中文。 */
public enum ScoringUnit {

    PER_ITEM("每具"),
    PER_PLACE("每处"),
    PER_POINT("每项"),
    PER_TIME("每次"),
    PER_PERSON("每人");

    private final String label;

    ScoringUnit(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** 枚举码（大小写不敏感）或中文名 → 枚举；无法识别返回 empty。 */
    public static Optional<ScoringUnit> fromText(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        for (ScoringUnit value : values()) {
            if (value.name().equals(text.toUpperCase(Locale.ROOT)) || value.label.equals(text)) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }
}
