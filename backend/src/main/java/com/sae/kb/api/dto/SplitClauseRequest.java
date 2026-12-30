package com.sae.kb.api.dto;

/** 条款拆分请求：splitAt 为在原正文中的拆分位置（1..len-1），newClauseNo 必填且版本内唯一。 */
public record SplitClauseRequest(Integer splitAt, String newClauseNo, String newTitle) {
}
