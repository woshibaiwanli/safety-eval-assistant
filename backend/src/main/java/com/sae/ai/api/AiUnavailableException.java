package com.sae.ai.api;

/**
 * AI 不可用（未配置、超时、限流、输出非法、预算耗尽、熔断）：调用方按降级矩阵处理（F1 返回候选 + NOT_GENERATED；
 * 向量通道失败则只用关键词）。message 为中文可读原因，不包含密钥/URL。
 */
public class AiUnavailableException extends RuntimeException {

    private final AiDegradeReason reason;

    public AiUnavailableException(AiDegradeReason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public AiUnavailableException(AiDegradeReason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public AiDegradeReason reason() {
        return reason;
    }
}
