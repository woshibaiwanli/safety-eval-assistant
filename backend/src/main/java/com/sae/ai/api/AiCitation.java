package com.sae.ai.api;

import java.util.List;

/**
 * 引文：quote 一律由后端按 clauseId 回填原文（模型不产出原文），statusAtCitation 固化引用时状态，
 * currentStatus 是展示时派生值（不得覆盖 statusAtCitation）。
 */
public record AiCitation(
        String clauseId,
        String standardVersionId,
        String version,
        String standardNo,
        String clauseNo,
        String quote,
        List<AiAnchor> anchors,
        String statusAtCitation,
        String currentStatus) {
}
