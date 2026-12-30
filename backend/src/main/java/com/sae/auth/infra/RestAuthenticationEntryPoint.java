package com.sae.auth.infra;

import com.sae.common.api.ProblemResponseWriter;
import com.sae.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/** 未登录/会话失效：401 + Problem Details（SAE-AUTH-3001），不重定向到登录页（前后端分离）。 */
public class RestAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ProblemResponseWriter writer;

    public RestAuthenticationEntryPoint(ProblemResponseWriter writer) {
        this.writer = writer;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        writer.write(request, response, ErrorCode.AUTH_3001, "未登录或会话已失效，请重新登录", List.of());
    }
}
