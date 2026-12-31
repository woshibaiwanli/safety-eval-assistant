package com.sae.retrieval.api.dto;

/** 检索分阶段耗时（毫秒）。totalMs 与 SearchResponse.tookMs 相同。 */
public record TimingDto(
        long normalizeMs,
        long keywordMs,
        long vectorMs,
        long rerankMs,
        long totalMs) {
}
