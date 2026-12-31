package com.sae.ai.api;

/** AI 产物状态（三值，永不承载 CONFIRMED/REJECTED 等人工业务态）。 */
public enum AiStatus {
    NOT_GENERATED,
    GENERATED_DRAFT,
    INSUFFICIENT_EVIDENCE
}
