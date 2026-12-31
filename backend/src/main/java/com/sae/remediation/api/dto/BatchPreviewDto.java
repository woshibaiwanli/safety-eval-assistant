package com.sae.remediation.api.dto;

import java.util.List;

/**
 * 批量整改预览响应（M6 F4-2，POST /api/remediations/batch/preview）：
 * 同步解析 + 逐行校验，不写库不生成。
 *
 * <p>计数口径：totalRows = 解析到的全部数据行；validRows = OK + SKIP（合法可处理，含将跳过的行）；
 * invalidRows = ERROR；estimatedCalls = OK 行数 × 2（每行预计 2 次 AI 调用，只统计会生成方案的行）。</p>
 */
public record BatchPreviewDto(
        String fileId,
        String format,
        int totalRows,
        int validRows,
        int invalidRows,
        long estimatedCalls,
        BudgetDto budget,
        List<RowDto> rows,
        List<String> warnings) {

    /** 当日 AI 调用预算（enough = 本次预计调用不超当日剩余额度）。 */
    public record BudgetDto(int dailyCallLimit, long usedToday, boolean enough) {
    }

    /** 单行预览：status = OK/ERROR/SKIP；errors 为该行错误明细（SKIP 也有一条信息性错误项）。 */
    public record RowDto(int rowNo, String issueId, String supplement, String ownerOverride,
                         String deadlineOverride, String issueState, String status, List<RowErrorDto> errors) {
    }

    /** 行错误明细（column 为 xlsx 列名，任务级/信息性错误用 "-"）。 */
    public record RowErrorDto(String column, String reason) {
    }
}
