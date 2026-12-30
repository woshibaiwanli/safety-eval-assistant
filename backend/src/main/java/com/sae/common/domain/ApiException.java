package com.sae.common.domain;

import java.util.List;

/**
 * 业务异常：携带错误码、面向用户的 detail、可选字段级错误与当前版本（乐观锁冲突时用于前端提示）。
 * 由 {@code GlobalExceptionHandler} 统一翻译为 RFC 9457 Problem Details。
 */
public class ApiException extends RuntimeException {

    private final ErrorCode errorCode;
    private final List<FieldErrorItem> fieldErrors;
    private final Integer currentVersion;

    public ApiException(ErrorCode errorCode, String detail) {
        this(errorCode, detail, List.of(), null);
    }

    public ApiException(ErrorCode errorCode, String detail, List<FieldErrorItem> fieldErrors) {
        this(errorCode, detail, fieldErrors, null);
    }

    public ApiException(ErrorCode errorCode, String detail, Integer currentVersion, List<FieldErrorItem> fieldErrors) {
        this(errorCode, detail, fieldErrors, currentVersion);
    }

    private ApiException(ErrorCode errorCode, String detail, List<FieldErrorItem> fieldErrors, Integer currentVersion) {
        super(detail == null ? errorCode.title() : detail);
        this.errorCode = errorCode;
        this.fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
        this.currentVersion = currentVersion;
    }

    public static ApiException conflict(ErrorCode code, String detail, int currentVersion) {
        return new ApiException(code, detail, currentVersion, List.of());
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    public List<FieldErrorItem> fieldErrors() {
        return fieldErrors;
    }

    public Integer currentVersion() {
        return currentVersion;
    }
}
