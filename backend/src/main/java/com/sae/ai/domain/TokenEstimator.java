package com.sae.ai.domain;

/**
 * Token 用量估算：按字符数近似 token（中文 1 字≈1 token 量级，英文实际更少）。
 *
 * <p>仅用于预算护栏与 ai_call_log 留痕的兜底估算，不是精确分词；真实模型响应带 usage 时以 usage 为准。</p>
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    /** 估算 token 数：{@code Math.max(1, text == null ? 0 : text.length())}。 */
    public static int estimate(String text) {
        return Math.max(1, text == null ? 0 : text.length());
    }
}
