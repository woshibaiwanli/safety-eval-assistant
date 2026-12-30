package com.sae.kb.domain;

import java.util.List;

/** 发布校验结果：passed = blockers 为空；warnings 不阻塞发布。 */
public record CheckResult(boolean passed, List<CheckItem> blockers, List<CheckItem> warnings) {

    public CheckResult {
        blockers = blockers == null ? List.of() : List.copyOf(blockers);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
