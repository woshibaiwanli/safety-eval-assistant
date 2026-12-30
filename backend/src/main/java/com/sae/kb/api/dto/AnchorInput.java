package com.sae.kb.api.dto;

/** 条款锚点入参（用于新增/整体替换条款锚点；逐项校验 page≥1、charStart≥0、charEnd&gt;charStart）。 */
public record AnchorInput(Integer page, Integer charStart, Integer charEnd, String clauseNoPath, String fileId) {
}
