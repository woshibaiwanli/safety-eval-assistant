package com.sae.ledger.api;

import com.sae.ledger.api.dto.LedgerStatsDto;

/**
 * 复核台账统计只读端口（M8 Agent 化）：供 agent 模块的 ledger_stats 工具读取真实台账统计。
 * 以调用方（当前登录用户）身份执行；projectId 为空表示全部项目。
 */
public interface LedgerStatsPort {

    /** 与 `GET /api/ledger/stats?projectId=` 同口径（不含作废的合计 + 作废条数单列）。 */
    LedgerStatsDto stats(String projectId);
}
