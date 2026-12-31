package com.sae.retrieval.api.dto;

import java.util.List;

/**
 * 已校验的检索入参（由 {@code com.sae.retrieval.app.SearchRequestParser} 从原始 JSON Map 严格解析，错误码统一 SAE-RET-1001）。
 *
 * @param query                  去首尾空白后的原始问题（长度 2–500）
 * @param libraryIds             限定标准文档 id（null = 全部已发布库；非空列表；空数组在解析阶段即被拒绝）
 * @param projectId              可选项目 id（用于档案上下文与行业推断，不硬过滤）
 * @param topK                   返回条数 1..maxTopK（默认 defaultTopK=5）
 * @param industry               行业码精确过滤（可空）
 * @param domain                 领域标签（可空）
 * @param mandatoryOnly          仅强制条款（默认 false）
 * @param includeHistory         含已废止/被替代历史版本（默认 false）
 * @param includeCustomUnverified 含未官方核验的自定义标准（默认 true）
 */
public record SearchRequest(
        String query,
        List<Long> libraryIds,
        Long projectId,
        int topK,
        String industry,
        String domain,
        boolean mandatoryOnly,
        boolean includeHistory,
        boolean includeCustomUnverified) {
}
