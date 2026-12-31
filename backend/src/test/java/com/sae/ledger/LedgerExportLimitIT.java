package com.sae.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.ledger.support.LedgerSeeder;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * 台账导出行数上限测试：上限可配置（{@code sae.ledger.export-max-rows}，默认 1000），
 * 这里设为 2 并插 3 行验证 400 SAE-LEDGER-1002，避免为测试真的插入 1001 行数据。
 */
@TestPropertySource(properties = "sae.ledger.export-max-rows=2")
class LedgerExportLimitIT extends IntegrationTestBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void seedThreeRows() {
        LedgerSeeder seeder = new LedgerSeeder(jdbcTemplate);
        long adminId = seeder.userId("admin");
        long projectId = seeder.insertProject("导出上限项目", "PJ-LEDGER-LIMIT", adminId);
        for (int i = 1; i <= 3; i++) {
            seeder.insertLedgerRow(projectId, "CONFIRMED",
                    OffsetDateTime.of(2026, 12, 1, 10, 0, i, 0, ZoneOffset.ofHours(8)),
                    "COMPLIANCE", "GENERAL", "6.1.1", "R-FIRE-001", "1.00", "CALCULATED", "COMPLETE",
                    "导出上限测试条目 " + i, null, null);
        }
    }

    @Test
    void exportOverConfiguredLimitIsRejectedWithLedger1002() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);

        api.post("/api/ledger/export", java.util.Map.of());
        assertProblem(api, 400, "SAE-LEDGER-1002");
        assertThat(api.body()).contains("缩小筛选范围").contains("2 行");

        // 缩小筛选范围后（只留 2 条）可正常导出
        api.post("/api/ledger/export", java.util.Map.of("q", "导出上限测试条目 1"));
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat(api.response().getHeader("X-Export-Rows")).isEqualTo("1");
    }
}
