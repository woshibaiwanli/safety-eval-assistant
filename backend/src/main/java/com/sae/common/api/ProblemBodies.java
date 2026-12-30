package com.sae.common.api;

import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;

/**
 * 统一的 Problem Details 响应体（RFC 9457 + code + traceId + fieldErrors + currentVersion）。
 *
 * <p>用 Map 而不是 ProblemDetail：需要同时供 @RestControllerAdvice 与 Security 过滤器/处理器手写 JSON，
 * 只有一份字段定义才能保证 401/403（Spring Security 写）与 400/404/409/500（MVC 写）的形态完全一致。</p>
 */
public final class ProblemBodies {

    public static final String TRACE_ID_MDC_KEY = "traceId";
    public static final String TRACE_ID_HEADER = "X-Trace-Id";
    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    private ProblemBodies() {
    }

    public static Map<String, Object> of(ErrorCode code, String detail, String instancePath,
                                         List<FieldErrorItem> fieldErrors, Integer currentVersion) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", code.title());
        body.put("status", code.httpStatus());
        body.put("detail", (detail == null || detail.isBlank()) ? code.title() : detail);
        if (instancePath != null && !instancePath.isBlank()) {
            body.put("instance", instancePath);
        }
        body.put("code", code.code());
        body.put("traceId", currentTraceId());
        if (fieldErrors != null && !fieldErrors.isEmpty()) {
            body.put("fieldErrors", fieldErrors);
        }
        if (currentVersion != null) {
            body.put("currentVersion", currentVersion);
        }
        return body;
    }

    public static String currentTraceId() {
        String traceId = MDC.get(TRACE_ID_MDC_KEY);
        return traceId == null ? "" : traceId;
    }

    /** 仅用于测试或非请求上下文：按错误码取 HTTP 状态枚举。 */
    public static HttpStatus statusOf(ErrorCode code) {
        return HttpStatus.valueOf(code.httpStatus());
    }
}
