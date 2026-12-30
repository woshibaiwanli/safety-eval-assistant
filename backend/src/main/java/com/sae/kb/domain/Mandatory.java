package com.sae.kb.domain;

/**
 * 条款强制属性：强制（MANDATORY）/ 推荐（RECOMMENDED）/ 未标注（UNSPECIFIED）。
 * 声明顺序即强弱顺序（MANDATORY &gt; RECOMMENDED &gt; UNSPECIFIED），合并条款时取 ordinal 更小者。
 */
public enum Mandatory {
    MANDATORY,
    RECOMMENDED,
    UNSPECIFIED;

    /** 取两者中更强的属性（ordinal 越小越强）。 */
    public static Mandatory stronger(Mandatory a, Mandatory b) {
        if (a == null) {
            return b == null ? UNSPECIFIED : b;
        }
        if (b == null) {
            return a;
        }
        return a.ordinal() <= b.ordinal() ? a : b;
    }
}
