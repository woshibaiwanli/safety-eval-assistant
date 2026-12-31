package com.sae.batch.api;

/**
 * 行级重试结果（M6）：POST /api/jobs/{jobId}/items/{itemId}/retry 与
 * POST /api/jobs/{jobId}/items/retry 的 202 响应体。批量重试 itemId 为 null，resetCount 为重置行数。
 */
public record JobRetryResult(String jobId, String itemId, int resetCount) {
}
