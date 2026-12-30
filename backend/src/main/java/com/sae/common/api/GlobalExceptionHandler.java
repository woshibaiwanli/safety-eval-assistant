package com.sae.common.api;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 全局异常 → RFC 9457 Problem Details（application/problem+json）。
 *
 * <p>安全约束：500 不对外暴露堆栈/SQL/类名，只回 traceId；越权/不存在统一按 404（由业务层抛出对应 PROJ-2001 等）。</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Object> handleApi(ApiException ex, HttpServletRequest request) {
        return build(ex.errorCode(), ex.getMessage(), request, ex.fieldErrors(), ex.currentVersion());
    }

    /** 兜底：控制器 @Valid 校验失败（未在控制器内用 BindingResult 显式转换时）。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Object> handleBeanValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        return build(ErrorCode.SYS_1001, null, request, ValidationErrors.from(ex.getBindingResult()), null);
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<Object> handleBind(BindException ex, HttpServletRequest request) {
        return build(ErrorCode.SYS_1001, null, request, ValidationErrors.from(ex.getBindingResult()), null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Object> handleMissingParam(MissingServletRequestParameterException ex, HttpServletRequest request) {
        List<FieldErrorItem> errors = List.of(FieldErrorItem.of(ex.getParameterName(), "缺少必填参数"));
        return build(ErrorCode.SYS_1001, "缺少必填请求参数：" + ex.getParameterName(), request, errors, null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Object> handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        List<FieldErrorItem> errors = List.of(new FieldErrorItem(ex.getName(), String.valueOf(ex.getValue()), "类型不正确"));
        return build(ErrorCode.SYS_1002, "参数格式不合法：" + ex.getName(), request, errors, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Object> handleNotReadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        return build(ErrorCode.SYS_1002, "请求体不是合法的 JSON 或字段类型不匹配", request, List.of(), null);
    }

    @ExceptionHandler({NoResourceFoundException.class})
    public ResponseEntity<Object> handleNoResource(Exception ex, HttpServletRequest request) {
        return build(ErrorCode.SYS_4001, "接口或资源不存在", request, List.of(), null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Object> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return build(ErrorCode.SYS_4002, "不支持的请求方法：" + ex.getMethod(), request, List.of(), null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return build(ErrorCode.AUTH_3003, "当前角色无权访问该资源", request, List.of(), null);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Object> handleAuthentication(AuthenticationException ex, HttpServletRequest request) {
        return build(ErrorCode.AUTH_3001, null, request, List.of(), null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception ex, HttpServletRequest request) {
        log.error("未处理异常 traceId={} uri={} msg={}", ProblemBodies.currentTraceId(), request.getRequestURI(), ex.getMessage(), ex);
        return build(ErrorCode.SYS_5000, "服务器内部错误，请稍后重试（可凭 traceId 反馈）", request, List.of(), null);
    }

    private ResponseEntity<Object> build(ErrorCode code, String detail, HttpServletRequest request,
                                         List<FieldErrorItem> fieldErrors, Integer currentVersion) {
        var body = ProblemBodies.of(code, detail, request.getRequestURI(), fieldErrors, currentVersion);
        return ResponseEntity.status(code.httpStatus()).contentType(PROBLEM_JSON).body(body);
    }
}
