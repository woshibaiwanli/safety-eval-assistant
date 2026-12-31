package com.sae.kb.api;

/** 条款锚点（与 kb_clause.anchors 的 JSON 结构一致：page 1 基；charStart/charEnd 为该页抽取文本内的 0 基偏移，end 开区间）。 */
public record KbAnchor(int page, int charStart, int charEnd, String clauseNoPath, String fileId) {
}
