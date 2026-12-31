package com.sae.ledger.api.dto;

/**
 * POST /api/ledger/export 请求体：与 GET /api/ledger 的筛选参数一致（无分页）。
 */
public record LedgerExportRequest(
        String projectId,
        String from,
        String to,
        String type,
        String severity,
        Boolean includeVoided,
        String q) {
}
