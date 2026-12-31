package com.sae.ledger.app;

import com.sae.ledger.api.LedgerStatsPort;
import com.sae.ledger.api.dto.LedgerStatsDto;
import org.springframework.stereotype.Service;

/** LedgerStatsPort 实现：委托 LedgerAppService.stats（其余筛选为空 = 全量口径，作废口径由服务内部处理）。 */
@Service
public class LedgerStatsPortImpl implements LedgerStatsPort {

    private final LedgerAppService ledgerAppService;

    public LedgerStatsPortImpl(LedgerAppService ledgerAppService) {
        this.ledgerAppService = ledgerAppService;
    }

    @Override
    public LedgerStatsDto stats(String projectId) {
        String normalized = (projectId == null || projectId.isBlank()) ? null : projectId.trim();
        return ledgerAppService.stats(normalized, null, null, null, null, null, null);
    }
}
