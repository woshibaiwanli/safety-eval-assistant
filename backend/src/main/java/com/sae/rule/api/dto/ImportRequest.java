package com.sae.rule.api.dto;

/** 规则导入请求体：{@code {"fileId":"12","commit":false}}；commit 缺省 false（仅预览）。 */
public record ImportRequest(String fileId, Boolean commit) {
}
