package com.sae.ai.api;

import java.util.List;

/** 向量化结果：vectors 与输入 texts 一一对应；modelId/dim 由实现写入，调用方不得假定。 */
public record EmbedResult(
        String modelId,
        int dim,
        List<float[]> vectors,
        int totalTokens,
        String aiCallId,
        boolean cacheHit,
        long durationMs) {
}
