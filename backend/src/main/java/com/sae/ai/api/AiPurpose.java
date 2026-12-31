package com.sae.ai.api;

/** AI 用途码（与 ai_call_log.purpose 的 CHECK 白名单一致）。 */
public enum AiPurpose {
    F1_MATCH,
    F2_INTERPRET,
    F3_EXTRACT,
    F3_NORMALIZE,
    F3_FOLLOWUP,
    F4_SINGLE,
    EMBED_QUERY,
    EMBED_DOC
}
