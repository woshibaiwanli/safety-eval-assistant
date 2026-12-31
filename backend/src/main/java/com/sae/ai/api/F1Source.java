package com.sae.ai.api;

import java.util.List;

/**
 * F1 重排的候选摘要（由检索层从 kb 读取后组装，ai 模块不查库）。
 *
 * @param clauseId        条款 ID
 * @param clauseNo        展示条款号
 * @param standardNo      标准编号
 * @param title           条款标题
 * @param excerpt         条款原文摘录（后端原样提供，模型不得改写）
 * @param keywordHitCount 关键词通道命中词数（确定性，供 Stub 与提示词参考）
 * @param rrfRank         RRF 融合后的序号（1 基）
 * @param matchedTerms    命中的关键词（供 Stub 生成说明与提示词参考）
 */
public record F1Source(
        String clauseId,
        String clauseNo,
        String standardNo,
        String title,
        String excerpt,
        int keywordHitCount,
        int rrfRank,
        List<String> matchedTerms) {
}
