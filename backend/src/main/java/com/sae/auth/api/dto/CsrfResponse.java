package com.sae.auth.api.dto;

/** GET /api/auth/csrf 响应：同时通过 Set-Cookie 写入同名 Cookie（前端读 cookie 放请求头）。 */
public record CsrfResponse(String token, String headerName, String cookieName) {
}
