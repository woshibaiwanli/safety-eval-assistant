package com.sae.ai.api;

import java.util.List;

/**
 * F1 重排命令：query 为用户原始问题；candidates 为待重排候选（≤8 条，RRF 顺序）；profileSummary 为企业档案摘要（可为空字符串）。
 * promptVersion 可空（空则取 active 版本）。
 */
public record F1RerankCommand(
        String query,
        List<F1Source> candidates,
        String profileSummary,
        String promptVersion,
        Long actorId,
        String refType,
        String refId) {

    public F1RerankCommand {
        if (candidates == null) {
            candidates = List.of();
        }
    }
}
