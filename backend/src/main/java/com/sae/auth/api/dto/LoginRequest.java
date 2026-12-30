package com.sae.auth.api.dto;

/** 登录入参。校验在 AuthAppService 内手动完成（错误码统一 AUTH-1001，字段级 fieldErrors）。 */
public record LoginRequest(String username, String password) {
}
