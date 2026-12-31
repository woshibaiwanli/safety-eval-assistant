package com.sae.interpret.api.dto;

/** 条款锚点（与 kb_clause.anchors 元素同构；page 1 基，charStart/charEnd 0 基）。 */
public record AnchorDto(int page, int charStart, int charEnd, String clauseNoPath, String fileId) {
}
