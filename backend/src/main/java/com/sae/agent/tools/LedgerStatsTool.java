package com.sae.agent.tools;

import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.AgentToolException;
import com.sae.agent.domain.ToolParameter;
import com.sae.ledger.api.LedgerStatsPort;
import com.sae.ledger.api.dto.LedgerStatsDto;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 工具 ledger_stats：查询复核台账统计（复用 LedgerStatsPort.stats，与 GET /api/ledger/stats 同口径，以当前登录用户身份执行）。
 *
 * <p>入参：projectId（可选，纯数字字符串；缺省表示全部项目）。结果只读真实台账统计（已确认/作废条数、扣分合计、
 * 待人工核定/证据待补条数、按类型/等级/条款分组），不产出任何新的分值。</p>
 */
@Component
public class LedgerStatsTool implements AgentTool {

    static final String NAME = "ledger_stats";

    private final LedgerStatsPort ledgerStatsPort;

    public LedgerStatsTool(LedgerStatsPort ledgerStatsPort) {
        this.ledgerStatsPort = ledgerStatsPort;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "查询复核台账统计（只读）：已确认条数、已作废条数、扣分合计（不含/含作废）、待人工核定条数、"
                + "证据待补条数，以及按问题类型/严重等级/条款号的分组统计。"
                + "可带 projectId（数字字符串）只统计指定项目，缺省为全部项目。";
    }

    @Override
    public List<ToolParameter> parameters() {
        return List.of(ToolParameter.str("projectId", false,
                "项目 ID（纯数字字符串，可选；缺省表示全部项目）"));
    }

    @Override
    public Object execute(Map<String, Object> arguments) {
        Object raw = arguments.get("projectId");
        String projectId = null;
        if (raw instanceof String text && !text.isBlank()) {
            projectId = text.strip();
            if (!projectId.matches("\\d{1,18}") || Long.parseLong(projectId) <= 0) {
                throw new AgentToolException("参数 projectId 必须为正整数（数字字符串）");
            }
        }

        LedgerStatsDto stats = ledgerStatsPort.stats(projectId);
        if (stats == null) {
            throw new AgentToolException("台账统计未返回结果");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("projectId", projectId);
        result.put("confirmedCount", stats.confirmedCount());
        result.put("voidedCount", stats.voidedCount());
        result.put("totalDeduction", nonNull(stats.totalDeduction()));
        result.put("totalDeductionIncludingVoided", nonNull(stats.totalDeductionIncludingVoided()));
        result.put("pendingManualCount", stats.pendingManualCount());
        result.put("pendingEvidenceCount", stats.pendingEvidenceCount());

        List<Map<String, Object>> byType = new ArrayList<>();
        if (stats.byType() != null) {
            for (LedgerStatsDto.TypeStat stat : stats.byType()) {
                if (stat == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("type", stat.type());
                row.put("count", stat.count());
                row.put("points", nonNull(stat.points()));
                byType.add(row);
            }
        }
        result.put("byType", byType);

        List<Map<String, Object>> bySeverity = new ArrayList<>();
        if (stats.bySeverity() != null) {
            for (LedgerStatsDto.SeverityStat stat : stats.bySeverity()) {
                if (stat == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("severity", stat.severity());
                row.put("count", stat.count());
                row.put("points", nonNull(stat.points()));
                bySeverity.add(row);
            }
        }
        result.put("bySeverity", bySeverity);

        List<Map<String, Object>> byClause = new ArrayList<>();
        if (stats.byClause() != null) {
            for (LedgerStatsDto.ClauseStat stat : stats.byClause()) {
                if (stat == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("clauseNo", stat.clauseNo());
                row.put("count", stat.count());
                row.put("points", nonNull(stat.points()));
                byClause.add(row);
            }
        }
        result.put("byClause", byClause);
        return result;
    }

    private static BigDecimal nonNull(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
