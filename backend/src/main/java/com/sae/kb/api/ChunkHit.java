package com.sae.kb.api;

import java.util.List;

/**
 * 检索命中的片段及其条款/版本元数据（kb 只读查询结果，不改表）。
 * cosine / keywordScore 仅对应通道填充（关键词通道 keywordScore 非空；向量通道 cosine 非空）。
 */
public record ChunkHit(
        long chunkId,
        long clauseId,
        long standardVersionId,
        long documentId,
        String standardNo,
        String standardName,
        String versionLabel,
        String clauseNo,
        String clauseTitle,
        short clauseLevel,
        String mandatory,
        String industryCode,
        List<String> domainTags,
        String content,
        String clauseText,
        List<KbAnchor> anchors,
        String effectStatus,
        boolean isCustomUnverified,
        Double cosine,
        Double keywordScore) {
}
