package com.sae.kb.api;

/** 检索范围统计（用于“已检索范围”说明与检索测试页）。 */
public record ScopeStats(int documents, int versions, int clauses, int chunks, int indexedChunks) {
}
