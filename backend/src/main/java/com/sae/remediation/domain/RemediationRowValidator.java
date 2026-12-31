package com.sae.remediation.domain;

import java.util.List;

/**
 * 批量整改行校验器（纯 Java，M6 F4-2）：预览与任务执行共用同一套行级规则，保证口径一致。
 *
 * <p>校验顺序（命中即止，首个错误为该行主错误）：</p>
 * <ol>
 *   <li>问题单ID 必填且必须为数字；</li>
 *   <li>问题单不存在（端口返回 null / 已软删除）→ ERROR；</li>
 *   <li>问题单未确认（非 CONFIRMED）→ ERROR（批量仅处理已确认问题单，DRAFT_REFERENCE 不允许进批量）；</li>
 *   <li>问题单不属于提交者（且提交者非 ADMIN）→ ERROR；</li>
 *   <li>已有未删除整改方案 → SKIP（不算失败，任务执行时直接跳过并推进进度）；</li>
 *   <li>其余 → OK。</li>
 * </ol>
 */
public final class RemediationRowValidator {

    /** 行状态：OK（可生成）/ ERROR（存在错误）/ SKIP（已有方案，将跳过）。 */
    public static final String STATUS_OK = "OK";
    public static final String STATUS_ERROR = "ERROR";
    public static final String STATUS_SKIP = "SKIP";

    private RemediationRowValidator() {
    }

    /** 行校验输入：问题单事实（不存在传 null）、提交者与归属信息。 */
    public record RowIssue(Long issueId, String state, Long createdBy, boolean hasActiveRemediation) {
    }

    /** 单条行错误（column 为 xlsx 列名；SKIP/任务级错误用 "-"）。 */
    public record RowError(String column, String reason) {
    }

    /** 校验结论：状态 + 全部错误（OK 时为空列表）。 */
    public record Verdict(String status, List<RowError> errors) {
    }

    /**
     * 校验一行。
     *
     * @param issueIdText      单元格原文（trim 后）
     * @param issue            问题单事实（问题单不存在/已删除传 null）
     * @param submitterUserId  任务提交者 userId
     * @param submitterIsAdmin 提交者是否 ADMIN
     */
    public static Verdict validate(String issueIdText, RowIssue issue, long submitterUserId,
                                   boolean submitterIsAdmin) {
        // ① 问题单ID 必填
        if (issueIdText == null || issueIdText.isBlank()) {
            return error("问题单ID", "问题单ID 不能为空");
        }
        // ② 必须为数字
        Long issueId = parseLongStrict(issueIdText);
        if (issueId == null) {
            return error("问题单ID", "问题单ID 必须为数字");
        }
        // ③ 问题单存在性
        if (issue == null) {
            return error("问题单ID", "问题单不存在");
        }
        // ④ 状态：批量仅处理已确认问题单
        if (!"CONFIRMED".equals(issue.state())) {
            return error("问题单ID", "问题单未确认，批量仅处理已确认问题单（当前状态 " + issue.state() + "）");
        }
        // ⑤ 归属：本人名下问题单（ADMIN 可处理任何人名下问题单）
        if (!submitterIsAdmin && issue.createdBy() != null && issue.createdBy() != submitterUserId) {
            return error("问题单ID", "问题单不属于当前用户，批量仅处理提交者名下问题单");
        }
        // ⑥ 已有方案 → SKIP（信息性错误项，前端展示用）
        if (issue.hasActiveRemediation()) {
            return new Verdict(STATUS_SKIP,
                    List.of(new RowError("-", "该问题单已存在整改方案，将跳过")));
        }
        return new Verdict(STATUS_OK, List.of());
    }

    private static Verdict error(String column, String reason) {
        return new Verdict(STATUS_ERROR, List.of(new RowError(column, reason)));
    }

    /** 严格十进制整数（不合法返回 null）。 */
    private static Long parseLongStrict(String text) {
        String value = text.trim();
        if (value.isEmpty() || value.length() > 19) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
