package com.sae.common.api;

import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 过滤器 / Spring Security 处理器里手写 Problem Details（这些地方还没进入 DispatcherServlet，
 * 拿不到 @RestControllerAdvice），字段与 {@link GlobalExceptionHandler} 完全一致。
 */
@Component
public class ProblemResponseWriter {

    private final ObjectMapper objectMapper;

    public ProblemResponseWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code,
                      String detail, List<FieldErrorItem> fieldErrors) throws IOException {
        write(request, response, code, detail, fieldErrors, null);
    }

    public void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code,
                      String detail, List<FieldErrorItem> fieldErrors, Integer currentVersion) throws IOException {
        if (response.isCommitted()) {
            return;
        }
        Object instance = request.getAttribute("jakarta.servlet.error.request_uri");
        String path = instance != null ? instance.toString() : request.getRequestURI();
        Map<String, Object> body = ProblemBodies.of(code, detail, path, fieldErrors, currentVersion);
        response.setStatus(code.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), body);
        response.getWriter().flush();
    }
}
