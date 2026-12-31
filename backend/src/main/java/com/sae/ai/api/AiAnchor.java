package com.sae.ai.api;

/** 引文锚点（与 kb_clause.anchors 元素同构）。 */
public record AiAnchor(int page, int charStart, int charEnd, String clauseNoPath, String fileId) {
}
