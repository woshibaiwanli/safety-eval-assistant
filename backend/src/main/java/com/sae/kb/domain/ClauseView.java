package com.sae.kb.domain;

import java.util.List;

/** 发布校验涉及的条款视图（domain 输入记录，只含校验需要的字段）。 */
public record ClauseView(long clauseId, String clauseNo, String textContent, Mandatory mandatory,
                         List<String> domainTags, List<Anchor> anchors) {

    public ClauseView {
        domainTags = domainTags == null ? List.of() : List.copyOf(domainTags);
        anchors = anchors == null ? List.of() : List.copyOf(anchors);
    }
}
