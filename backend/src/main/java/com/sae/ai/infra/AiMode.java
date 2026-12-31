package com.sae.ai.infra;

/** AI 运行模式：STUB（默认，确定性零成本）与 REAL（OpenAI 兼容接口）。 */
public enum AiMode {
    STUB,
    REAL
}
