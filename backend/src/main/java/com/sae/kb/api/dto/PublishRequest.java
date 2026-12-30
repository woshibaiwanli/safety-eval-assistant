package com.sae.kb.api.dto;

/** 发布请求：checkToken 为 publish-check 返回的一次性令牌；note 为发布备注（≤500，可空）。 */
public record PublishRequest(String checkToken, String note) {
}
