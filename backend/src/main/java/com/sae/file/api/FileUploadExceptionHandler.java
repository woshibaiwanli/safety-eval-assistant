package com.sae.file.api;

import com.sae.common.api.ProblemBodies;
import com.sae.common.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/**
 * 上传超限的统一翻译：Servlet 容器在进入 Controller 前就因 multipart 大小上限抛异常，
 * 这里转成与 file 模块一致的 413 SAE-FILE-1002（其余异常仍由 common 的 GlobalExceptionHandler 处理）。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class FileUploadExceptionHandler {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Object> handleMaxUploadSize(MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return tooLarge(request);
    }

    /** 某些容器/解析器把超限包在普通 MultipartException 里；沿 cause 链识别。 */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<Object> handleMultipart(MultipartException ex, HttpServletRequest request) {
        Throwable current = ex;
        while (current != null) {
            if (current instanceof MaxUploadSizeExceededException) {
                return tooLarge(request);
            }
            current = current.getCause();
        }
        return problem(ErrorCode.SYS_1001, "上传请求格式不正确（multipart/form-data 解析失败）", request);
    }

    private static ResponseEntity<Object> tooLarge(HttpServletRequest request) {
        return problem(ErrorCode.FILE_1002, "文件大小超过上限", request);
    }

    private static ResponseEntity<Object> problem(ErrorCode code, String detail, HttpServletRequest request) {
        Map<String, Object> body = ProblemBodies.of(code, detail, request.getRequestURI(), List.of(), null);
        return ResponseEntity.status(code.httpStatus())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }
}
