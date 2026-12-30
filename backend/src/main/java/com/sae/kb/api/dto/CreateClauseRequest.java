package com.sae.kb.api.dto;

import java.util.List;

/** 新增条款请求（追加到版本末尾）；可选字段缺省时取默认值，见 ClauseAppService。 */
public record CreateClauseRequest(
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
