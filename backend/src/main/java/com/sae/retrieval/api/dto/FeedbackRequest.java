package com.sae.retrieval.api.dto;

/**
 * 检索候选反馈入参（POST /api/retrieval/feedback）。
 *
 * @param retrievalLogId 可空；非空须为已存在的 retrieval_log id（数字字符串），否则 404 SAE-RET-2001
 * @param clauseId       被反馈条款 id（数字字符串），不存在 → 404 SAE-RET-2001
 * @param reason         反馈原因码（大小写不敏感）：NOT_RELEVANT / CROSS_INDUSTRY / WRONG_CLAUSE_NO / QUOTE_MISMATCH
 * @param note           备注（可空，≤500 字）
 */
public record FeedbackRequest(
        String retrievalLogId,
        String clauseId,
        String reason,
        String note) {
}
