package com.sae.batch.api;

/**
 * 任务行（job_item）只读视图（M6 行级任务/行级重试用）。
 *
 * <p>resultJson 为原始 JSON 文本：行载荷（rowNo/issueId/补充说明/覆盖列/原始内容）与行结果
 * （remediationId/version 等）都存在 {@code job_item.result} jsonb 里（V7 现有结构，不加列）。</p>
 */
public record JobItemView(
        long id,
        long jobId,
        int seqNo,
        Integer rowNo,
        String refType,
        String refId,
        String state,
        int attempt,
        String errorCode,
        String errorMessage,
        String resultJson) {
}
