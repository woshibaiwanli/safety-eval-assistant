package com.sae.ledger.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 复核台账配置（sae.ledger.*，见 application.yml）。
 *
 * <p>exportMaxRows：导出最大行数，默认 1000；超出返回 400 SAE-LEDGER-1002。
 * 做成可配置是为了让集成测试可以把上限调小（如 2），不必真的插入 1001 行数据。</p>
 */
@ConfigurationProperties(prefix = "sae.ledger")
public record LedgerProperties(int exportMaxRows) {

    public LedgerProperties {
        if (exportMaxRows <= 0) {
            exportMaxRows = 1000;
        }
    }
}
