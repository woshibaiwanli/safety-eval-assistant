package com.sae.common.infra;

import com.sae.common.api.ProblemBodies;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 全链路 traceId：优先沿用调用方传入的 X-Request-Id（仅允许安全字符、≤64），否则生成 16 位十六进制；
 * 写入 MDC（日志）、请求属性与响应头 X-Trace-Id，供 Problem Details / 审计 / 前端报错反馈串联。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String TRACE_ID_ATTRIBUTE = "sae.traceId";
    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9_.-]{8,64}$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(ProblemBodies.REQUEST_ID_HEADER);
        String traceId = (incoming != null && SAFE_ID.matcher(incoming).matches())
                ? incoming
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        request.setAttribute(TRACE_ID_ATTRIBUTE, traceId);
        MDC.put(ProblemBodies.TRACE_ID_MDC_KEY, traceId);
        response.setHeader(ProblemBodies.TRACE_ID_HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(ProblemBodies.TRACE_ID_MDC_KEY);
        }
    }
}
