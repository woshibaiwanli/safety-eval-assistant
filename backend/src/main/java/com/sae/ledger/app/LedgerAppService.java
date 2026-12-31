package com.sae.ledger.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.ledger.api.dto.LedgerDto;
import com.sae.ledger.api.dto.LedgerExportRequest;
import com.sae.ledger.api.dto.LedgerStatsDto;
import com.sae.ledger.infra.LedgerProperties;
import com.sae.ledger.infra.LedgerQueryRepository;
import com.sae.ledger.infra.LedgerQueryRepository.LedgerRow;
import com.sae.ledger.infra.LedgerXlsxWriter;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 复核台账应用服务（契约 §B3；任何登录用户可读）。
 *
 * <ul>
 *   <li>list：分页列表，默认不含作废（includeVoided=false）；</li>
 *   <li>stats：统计（作废条目始终参与统计；分组只统计非作废行）；</li>
 *   <li>export：行数超 {@code sae.ledger.export-max-rows}（默认 1000）→ 400 SAE-LEDGER-1002；
 *       生成 xlsx 字节 + 响应头所需信息；写审计 LEDGER_EXPORTED（导出不落幂等表，仅审计——偏差已裁决）。</li>
 * </ul>
 *
 * <p>不依赖 issue.api：台账查询全部直查 issue_ledger（q 匹配的 normalized_text 冗余在台账表中），
 * 与并行开发中的 issue 模块零耦合。</p>
 */
@Service
public class LedgerAppService {

    private final LedgerQueryRepository repository;
    private final LedgerProperties properties;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder audit;

    public LedgerAppService(LedgerQueryRepository repository, LedgerProperties properties,
                            CurrentUserProvider currentUserProvider, AuditRecorder audit) {
        this.repository = repository;
        this.properties = properties;
        this.currentUserProvider = currentUserProvider;
        this.audit = audit;
    }

    /** GET /api/ledger：分页台账列表；默认不含作废行。 */
    @Transactional(readOnly = true)
    public PageResponse<LedgerDto> list(String projectId, String from, String to, String type, String severity,
                                        Boolean includeVoided, String q, Integer page, Integer pageSize) {
        currentUserProvider.requireCurrent();
        LedgerFilter filter = LedgerFilter.parse(projectId, from, to, type, severity, includeVoided, q);
        PageQuery pageQuery = PageQuery.of(page, pageSize);
        long total = repository.count(filter);
        List<LedgerDto> items = total == 0 ? List.of()
                : repository.search(filter, pageQuery.pageSize(), pageQuery.offset()).stream()
                        .map(LedgerAppService::toDto).toList();
        return PageResponse.of(items, pageQuery, total);
    }

    /** GET /api/ledger/stats：统计；作废条目始终参与统计（与 includeVoided 无关）。 */
    @Transactional(readOnly = true)
    public LedgerStatsDto stats(String projectId, String from, String to, String type, String severity,
                                Boolean includeVoided, String q) {
        currentUserProvider.requireCurrent();
        LedgerFilter filter = LedgerFilter.parse(projectId, from, to, type, severity, includeVoided, q).forStats();
        LedgerQueryRepository.StatsSummaryRow summary = repository.statsSummary(filter);
        return new LedgerStatsDto(
                summary.confirmedCount(),
                summary.voidedCount(),
                summary.totalDeduction(),
                summary.totalDeductionIncludingVoided(),
                summary.pendingManualCount(),
                summary.pendingEvidenceCount(),
                repository.groupByType(filter).stream()
                        .map(g -> new LedgerStatsDto.TypeStat(g.key(), g.count(), g.points())).toList(),
                repository.groupBySeverity(filter).stream()
                        .map(g -> new LedgerStatsDto.SeverityStat(g.key(), g.count(), g.points())).toList(),
                repository.groupByClauseTop10(filter).stream()
                        .map(g -> new LedgerStatsDto.ClauseStat(g.key(), g.count(), g.points())).toList());
    }

    /**
     * POST /api/ledger/export：行数超上限 → 400 SAE-LEDGER-1002；否则生成 xlsx 并写审计。
     *
     * @param body 导出筛选（可为空 = 全量默认口径）
     */
    @Transactional
    public LedgerExport export(LedgerExportRequest body) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());
        LedgerExportRequest req = body == null
                ? new LedgerExportRequest(null, null, null, null, null, null, null) : body;
        LedgerFilter filter = LedgerFilter.parse(req.projectId(), req.from(), req.to(), req.type(),
                req.severity(), req.includeVoided(), req.q());

        long total = repository.count(filter);
        int maxRows = properties.exportMaxRows();
        if (total > maxRows) {
            throw new ApiException(ErrorCode.LEDGER_1002,
                    "导出行数超过 " + maxRows + " 行（当前 " + total + " 行），请缩小筛选范围");
        }

        List<LedgerRow> rows = repository.search(filter, maxRows, 0);
        byte[] bytes = LedgerXlsxWriter.write(rows);
        String scope = scopeSummary(filter);
        OffsetDateTime generatedAt = OffsetDateTime.now(LedgerFilter.DISPLAY_OFFSET);

        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.LEDGER_EXPORTED, userId,
                actor.username(), "LEDGER", "EXPORT", "导出复核台账（" + rows.size() + " 行）",
                mapOf("rows", String.valueOf(rows.size()), "scope", scope,
                        "generatedAt", generatedAt.toString())));

        return new LedgerExport(bytes, rows.size(), scope, generatedAt);
    }

    /** 导出结果：xlsx 字节 + 响应头所需信息（头在控制器组装）。 */
    public record LedgerExport(byte[] bytes, int rows, String scope, OffsetDateTime generatedAt) {
    }

    /** 筛选摘要串（X-Export-Scope 响应头）。 */
    private static String scopeSummary(LedgerFilter filter) {
        List<String> parts = new ArrayList<>();
        if (filter.projectId() != null) {
            parts.add("项目ID=" + filter.projectId());
        }
        if (filter.from() != null || filter.to() != null) {
            parts.add("确认时间=" + (filter.from() == null ? "…" : filter.from()) + "~"
                    + (filter.to() == null ? "…" : filter.to()));
        }
        if (filter.type() != null) {
            parts.add("问题类型=" + filter.type());
        }
        if (filter.severity() != null) {
            parts.add("严重等级=" + filter.severity());
        }
        if (filter.q() != null) {
            parts.add("关键词=" + filter.q());
        }
        parts.add(filter.includeVoided() ? "含作废=是" : "含作废=否");
        return String.join("；", parts);
    }

    private static LedgerDto toDto(LedgerRow row) {
        return new LedgerDto(
                String.valueOf(row.id()),
                String.valueOf(row.issueId()),
                row.issueState(),
                String.valueOf(row.projectId()),
                row.confirmedAt(),
                row.voidedAt(),
                row.voidReason(),
                row.issueType(),
                row.severity(),
                row.clauseNo(),
                row.ruleCode(),
                row.points(),
                row.pointsState(),
                row.evidenceStatus(),
                row.normalizedText());
    }

    /** 顺序化 Map（审计 detail）。 */
    private static java.util.LinkedHashMap<String, Object> mapOf(String... pairs) {
        java.util.LinkedHashMap<String, Object> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }
}
