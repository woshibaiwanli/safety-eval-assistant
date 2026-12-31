package com.sae.kb.api;

import java.util.List;

/**
 * 检索范围过滤（由检索层组装；kb 只按它拼 WHERE 条件）。
 *
 * @param libraryIds                限定标准文档 id（空列表/null = 全部已发布库）
 * @param industryCode              行业码精确过滤（可空）
 * @param domainTag                 领域标签包含过滤（可空；匹配 chunk.domain_tags）
 * @param mandatoryOnly             仅强制条款
 * @param includeHistory            含已废止/已被替代的历史版本（默认 false：只查 current + EFFECTIVE）
 * @param includeCustomUnverified   含未官方核验的自定义标准（默认 true；false 时排除 is_custom_unverified）
 */
public record SearchFilter(
        List<Long> libraryIds,
        String industryCode,
        String domainTag,
        boolean mandatoryOnly,
        boolean includeHistory,
        boolean includeCustomUnverified) {
}
