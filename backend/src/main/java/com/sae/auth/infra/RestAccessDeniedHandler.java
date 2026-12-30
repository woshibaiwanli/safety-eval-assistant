package com.sae.auth.infra;

import com.sae.common.api.ProblemResponseWriter;
import com.sae.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;

/** 403：CSRF 校验失败 → SAE-AUTH-3002；角色权限不足（含 @PreAuthorize 拒绝）→ SAE-AUTH-3003。 */
public class RestAccessDeniedHandler implements AccessDeniedHandler {

    private final ProblemResponseWriter writer;

    public RestAccessDeniedHandler(ProblemResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        if (accessDeniedException instanceof CsrfException) {
            writer.write(request, response, ErrorCode.AUTH_3002, "CSRF 校验失败，请刷新页面后重试", List.of());
        } else {
            writer.write(request, response, ErrorCode.AUTH_3003, "当前角色无权访问该资源", List.of());
        }
    }
}
