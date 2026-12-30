package com.sae.auth.api;

import com.sae.auth.api.dto.ChangePasswordRequest;
import com.sae.auth.api.dto.CsrfResponse;
import com.sae.auth.api.dto.LoginRequest;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证入口（/api/auth/**）。CSRF 由 Spring Security 过滤器统一校验：
 * 所有 POST/PUT/PATCH/DELETE 必须带 X-XSRF-TOKEN（值来自 GET /api/auth/csrf 下发的 cookie/响应体）。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** 取 CSRF 令牌：免登录；CookieCsrfTokenRepository 同时写 XSRF-TOKEN cookie（JS 可读）。 */
    @GetMapping("/csrf")
    public CsrfResponse csrf(HttpServletRequest request) {
        Object attribute = request.getAttribute(CsrfToken.class.getName());
        if (!(attribute instanceof CsrfToken token)) {
            throw new ApiException(ErrorCode.SYS_5000, "CSRF 防护未启用");
        }
        return new CsrfResponse(token.getToken(), token.getHeaderName(), "XSRF-TOKEN");
    }

    @PostMapping("/login")
    public CurrentUser login(@RequestBody LoginRequest body, HttpServletRequest request,
                             HttpServletResponse response) {
        return authService.login(body.username(), body.password(), clientIp(request), request, response);
    }

    @GetMapping("/me")
    public CurrentUser me() {
        return authService.me();
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(@RequestBody ChangePasswordRequest body,
                                               HttpServletRequest request, HttpServletResponse response) {
        authService.changePassword(body.oldPassword(), body.newPassword(), request, response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        authService.logout(request, response);
        return ResponseEntity.noContent().build();
    }

    /** 客户端 IP：仅信任本机 Nginx 透传的 X-Forwarded-For 首段（部署时 Nginx 覆写该头）。 */
    static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty() && first.length() <= 64) {
                return first;
            }
        }
        return request.getRemoteAddr();
    }
}
