package com.sae.retrieval.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.sae.kb.api.KbAnchor;
import java.util.List;

/**
 * 检索候选条款（字段名见契约 §3.4）。所有 id 为字符串；quote 为代表 chunk 原文（不截断），可回链。
 *
 * <p>isCustomUnverified 用 @JsonProperty 固定 JSON 名，避免 Jackson 对 is 前缀做 bean 风格改名。</p>
 */
public record SearchItem(
        String clauseId,
        String standardVersionId,
        String documentId,
        String standardNo,
        String standardName,
        String versionLabel,
        String clauseNo,
        String title,
        int clauseLevel,
        String mandatory,
        String effectStatus,
        @JsonProperty("isCustomUnverified")
        boolean isCustomUnverified,
        String industryCode,
        List<String> domainTags,
        List<KbAnchor> anchors,
        String quote,
        String chunkId,
        double score,
        ScoreBreakdown scoreBreakdown,
        String source,
        String relevance,
        String confidence,
        String matchReason,
        List<LinkedRuleDto> linkedRules) {
}
