package com.sae.kb.api.dto;

import java.util.List;

/** 修改条款请求：字段为 null 表示不改；domainTags/anchors 传入即整体替换。 */
public record UpdateClauseRequest(
        String clauseNo,
        String clausePath,
        String title,
        String textContent,
        Integer clauseLevel,
        String mandatory,
        String industryCode,
        List<String> domainTags,
        List<AnchorInput> anchors) {
}
