package com.sae.ledger.app;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 台账筛选条件（GET /api/ledger、GET /api/ledger/stats、POST /api/ledger/export 共用）。
 *
 * <p>解析与校验集中在这里，非法入参统一抛 400 SAE-LEDGER-1001 + fieldErrors：</p>
 * <ul>
 *   <li>projectId：可选，必须是正整数；</li>
 *   <li>from/to：可选，ISO 日期（yyyy-MM-dd），from 不得晚于 to，按 +08:00 自然日闭区间；</li>
 *   <li>type：可选，任意非空文本 ≤64 字（问题类型字典随规则演进，不在此硬编码枚举）；</li>
 *   <li>severity：可选，GENERAL / IMPORTANT / SEVERE；</li>
 *   <li>includeVoided：默认 false（列表不含作废；统计不受它影响，作废始终单独展示）；</li>
 *   <li>q：可选，模糊匹配 normalized_text，≤200 字。</li>
 * </ul>
 */
public record LedgerFilter(Long projectId, LocalDate from, LocalDate to, String type, String severity,
                           boolean includeVoided, String q) {

    /** 展示时区固定 +08:00（契约：时间 +08:00）。 */
    public static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private static final Set<String> SEVERITIES = Set.of("GENERAL", "IMPORTANT", "SEVERE");
    private static final int TYPE_MAX = 64;
    private static final int Q_MAX = 200;

    /**
     * 解析并校验筛选入参；任一非法 → 400 SAE-LEDGER-1001（一次性收集全部字段错误）。
     *
     * @param projectIdRaw 数字字符串或 null
     * @param fromRaw      ISO 日期字符串或 null
     * @param toRaw        ISO 日期字符串或 null
     * @param typeRaw      问题类型或 null
     * @param severityRaw  严重等级或 null
     * @param includeVoided 是否含作废（null 视为 false）
     * @param qRaw         关键词或 null
     */
    public static LedgerFilter parse(String projectIdRaw, String fromRaw, String toRaw, String typeRaw,
                                     String severityRaw, Boolean includeVoided, String qRaw) {
        List<FieldErrorItem> errors = new ArrayList<>();

        Long projectId = null;
        if (projectIdRaw != null && !projectIdRaw.isBlank()) {
            projectId = parseLongStrict(projectIdRaw.trim());
            if (projectId == null || projectId <= 0) {
                errors.add(new FieldErrorItem("projectId", projectIdRaw, "projectId 必须是正整数"));
            }
        }

        LocalDate from = null;
        if (fromRaw != null && !fromRaw.isBlank()) {
            from = parseDate(fromRaw.trim());
            if (from == null) {
                errors.add(new FieldErrorItem("from", fromRaw, "from 必须是 ISO 日期（yyyy-MM-dd）"));
            }
        }
        LocalDate to = null;
        if (toRaw != null && !toRaw.isBlank()) {
            to = parseDate(toRaw.trim());
            if (to == null) {
                errors.add(new FieldErrorItem("to", toRaw, "to 必须是 ISO 日期（yyyy-MM-dd）"));
            }
        }
        if (from != null && to != null && from.isAfter(to)) {
            errors.add(new FieldErrorItem("from", fromRaw, "from 不能晚于 to"));
        }

        String type = null;
        if (typeRaw != null && !typeRaw.isBlank()) {
            type = typeRaw.trim();
            if (type.length() > TYPE_MAX) {
                errors.add(new FieldErrorItem("type", typeRaw, "type 长度不能超过 " + TYPE_MAX + " 个字符"));
            }
        }

        String severity = null;
        if (severityRaw != null && !severityRaw.isBlank()) {
            severity = severityRaw.trim().toUpperCase(java.util.Locale.ROOT);
            if (!SEVERITIES.contains(severity)) {
                errors.add(new FieldErrorItem("severity", severityRaw,
                        "severity 非法，取值：GENERAL / IMPORTANT / SEVERE"));
            }
        }

        String q = null;
        if (qRaw != null && !qRaw.isBlank()) {
            q = qRaw.trim();
            if (q.length() > Q_MAX) {
                errors.add(new FieldErrorItem("q", qRaw, "q 长度不能超过 " + Q_MAX + " 个字符"));
            }
        }

        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.LEDGER_1001, "台账筛选入参不合法", errors);
        }
        return new LedgerFilter(projectId, from, to, type, severity, Boolean.TRUE.equals(includeVoided), q);
    }

    /**
     * 统计口径的筛选：作废条目始终参与统计（confirmedCount/voidedCount 分开展示），忽略 includeVoided。
     */
    public LedgerFilter forStats() {
        return new LedgerFilter(projectId, from, to, type, severity, true, q);
    }

    /** 确认时间过滤下界（含）：from 当天 00:00 +08:00；未传返回 null。 */
    public OffsetDateTime fromStart() {
        return from == null ? null : from.atStartOfDay(DISPLAY_OFFSET).toOffsetDateTime();
    }

    /** 确认时间过滤上界（不含）：to 次日 00:00 +08:00，构成 to 当天的闭区间；未传返回 null。 */
    public OffsetDateTime toEndExclusive() {
        return to == null ? null : to.plusDays(1).atStartOfDay(DISPLAY_OFFSET).toOffsetDateTime();
    }

    /** q 的 ILIKE 匹配串：%、_、\ 已转义，外层再由 SQL 拼 %…%。未传返回 null。 */
    public String qLikePattern() {
        if (q == null) {
            return null;
        }
        return q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** 严格十进制整数；不合法返回 null。 */
    private static Long parseLongStrict(String text) {
        if (text.isEmpty() || text.length() > 19) {
            return null;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
