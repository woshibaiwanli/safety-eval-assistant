package com.sae.kb.api.dto;

/** 条款锚点出参（字段与 kb_clause.anchors 的 jsonb 元素一致）。 */
public record AnchorDto(int page, int charStart, int charEnd, String clauseNoPath, String fileId) {
}
