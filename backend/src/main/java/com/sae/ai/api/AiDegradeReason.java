package com.sae.ai.api;

/** AI 降级原因（8 个枚举码，与 /api/meta/dictionaries 的 degradeReasons 对齐）。 */
public enum AiDegradeReason {
    EMBEDDING_UNAVAILABLE,
    AI_TIMEOUT,
    AI_RATE_LIMITED,
    AI_OUTPUT_INVALID,
    AI_BUDGET_EXCEEDED,
    AI_NOT_CONFIGURED,
    INSUFFICIENT_EVIDENCE,
    CIRCUIT_OPEN
}
