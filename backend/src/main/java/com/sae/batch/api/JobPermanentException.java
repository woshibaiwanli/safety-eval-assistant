package com.sae.batch.api;

/**
 * 不可重试的任务失败（如解析遇到扫描件/加密文件）：worker 立即把任务置 FAILED 并写入 errorCode/errorMessage。
 * 错误码由抛出方指定（由 {@code ErrorCode.code()} 得到，如 SAE-KB-2004）；不传则默认 SAE-JOB-4001。
 */
public class JobPermanentException extends RuntimeException {

    private final String errorCode;

    public JobPermanentException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
