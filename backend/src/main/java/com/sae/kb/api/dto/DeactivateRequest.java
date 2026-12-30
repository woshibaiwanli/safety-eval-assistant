package com.sae.kb.api.dto;

/**
 * 停用/替代执行请求：confirmToken 为 deactivate-preview 返回的一次性令牌，reason 必填 ≤500；
 * action / supersededByVersionId 可省略（省略时取令牌里记录的预览值；传了则必须与令牌一致，否则 KB_2007）。
 */
public record DeactivateRequest(String confirmToken, String reason, String action, String supersededByVersionId) {
}
