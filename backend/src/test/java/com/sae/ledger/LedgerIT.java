package com.sae.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.ledger.support.LedgerSeeder;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.io.ByteArrayInputStream;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 复核台账集成测试（契约 §B3）：列表分页/筛选/includeVoided、统计口径、导出 xlsx（头/公式注入防护/审计）、
 * 入参校验、未登录 401。
 *
 * <p>issue 模块尚在并行开发，测试数据不走向确认流程，直接用 jdbcTemplate 插 issue + issue_ledger 行
 * （{@link LedgerSeeder}）；不需要 DemoDataService（台账不依赖演示库，项目/档案行也直接插入）。</p>
 */
class LedgerIT extends IntegrationTestBase {

    private static final ZoneOffset CN = ZoneOffset.ofHours(8);

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    private LedgerSeeder seeder;
    private long project1;
    private long project2;

    @BeforeEach
    void seedLedgerFixture() {
        seeder = new LedgerSeeder(jdbcTemplate);
        long adminId = seeder.userId("admin");
        project1 = seeder.insertProject("台账测试项目一", "PJ-LEDGER-1", adminId);
        project2 = seeder.insertProject("台账测试项目二", "PJ-LEDGER-2", adminId);

        // 六行固定夹具：5 行已确认（其中 1 行属于项目二）+ 1 行已作废；ruleCode 带公式注入样本
        seeder.insertLedgerRow(project1, "CONFIRMED", at("2026-12-01T10:00:00"), "COMPLIANCE", "GENERAL",
                "6.1.1", "R-FIRE-001", "2.00", "CALCULATED", "PENDING_EVIDENCE",
                "2026-12-31 检查发现，机舱内灭火器共 2 具压力表超压", null, null);
        seeder.insertLedgerRow(project1, "CONFIRMED", at("2026-12-02T10:00:00"), "COMPLIANCE", "SEVERE",
                "6.2.1", "R-FIRE-002", "4.00", "PENDING_MANUAL", "COMPLETE",
                "风机塔筒照明失效，扣分需人工核定", null, null);
        seeder.insertLedgerRow(project1, "CONFIRMED", at("2026-12-03T10:00:00"), "MANAGEMENT", "GENERAL",
                "7.1.1", "=SUM(A1)", "1.00", "MANUAL_ADJUSTED", "PENDING_EVIDENCE",
                "检查记录缺失，需补齐并复核", null, null);
        seeder.insertLedgerRow(project1, "CONFIRMED", at("2026-11-30T10:00:00"), "SITE", "IMPORTANT",
                "8.1.1", "R-SITE-001", "3.00", "CALCULATED", "COMPLETE",
                "现场作业安全帽佩戴不规范", null, null);
        seeder.insertLedgerRow(project1, "VOIDED", at("2026-12-05T10:00:00"), "COMPLIANCE", "GENERAL",
                "6.1.1", "R-FIRE-001", "5.00", "CALCULATED", "PENDING_EVIDENCE",
                "重复录入的灭火器问题条目", at("2026-12-10T10:00:00"), "重复录入，作废不计分");
        seeder.insertLedgerRow(project2, "CONFIRMED", at("2026-12-20T10:00:00"), "COMPLIANCE", "GENERAL",
                "6.1.1", "R-FIRE-001", "1.00", "CALCULATED", "COMPLETE",
                "二期场站灭火器超期未检", null, null);
    }

    private static OffsetDateTime at(String iso) {
        return OffsetDateTime.parse(iso + "+08:00");
    }

    // ---------- 列表 ----------

    @Test
    void listPaginatesSortsAndExcludesVoidedByDefault() throws Exception {
        TestApi api = admin();

        api.get("/api/ledger");
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((Integer) api.json("$.total")).isEqualTo(5);
        assertThat((Integer) api.json("$.totalPages")).isEqualTo(1);
        // 按 confirmed_at 倒序：12-20 项目二 → 12-03 → 12-02 → 12-01 → 11-30
        assertThat((String) api.json("$.items[0].ledgerId")).isEqualTo("6");
        assertThat((String) api.json("$.items[0].issueState")).isEqualTo("CONFIRMED");
        assertThat((String) api.json("$.items[0].confirmedAt")).contains("2026-12-20").endsWith("+08:00");
        assertThat((String) api.json("$.items[1].ledgerId")).isEqualTo("3");
        assertThat((String) api.json("$.items[4].ledgerId")).isEqualTo("4");

        // 第二页
        api.get("/api/ledger?page=2&pageSize=2");
        assertThat((Integer) api.json("$.total")).isEqualTo(5);
        assertThat((String) api.json("$.items[0].ledgerId")).isEqualTo("2");

        // 默认不含作废；includeVoided=true 返回作废行且带 voidedAt/voidReason
        api.get("/api/ledger?includeVoided=true");
        assertThat((Integer) api.json("$.total")).isEqualTo(6);
        api.get("/api/ledger?includeVoided=true&q=重复录入");
        assertThat((Integer) api.json("$.total")).isEqualTo(1);
        assertThat((String) api.json("$.items[0].issueState")).isEqualTo("VOIDED");
        assertThat((String) api.json("$.items[0].voidReason")).isEqualTo("重复录入，作废不计分");
        String voidedAtText = api.json("$.items[0].voidedAt");
        assertThat(voidedAtText).contains("2026-12-10").contains("+08:00");
    }

    @Test
    void listFiltersByProjectTypeSeverityQ() throws Exception {
        TestApi api = admin();

        api.get("/api/ledger?projectId=" + project2);
        assertThat((Integer) api.json("$.total")).isEqualTo(1);
        assertThat((String) api.json("$.items[0].projectId")).isEqualTo(String.valueOf(project2));

        api.get("/api/ledger?type=COMPLIANCE");
        assertThat((Integer) api.json("$.total")).isEqualTo(3);

        api.get("/api/ledger?severity=GENERAL");
        assertThat((Integer) api.json("$.total")).isEqualTo(3);

        api.get("/api/ledger?q=灭火器");
        assertThat((Integer) api.json("$.total")).isEqualTo(2);

        api.get("/api/ledger?from=2026-12-01&to=2026-12-15");
        assertThat((Integer) api.json("$.total")).isEqualTo(3);

        api.get("/api/ledger?projectId=" + project2 + "&q=灭火器&severity=GENERAL");
        assertThat((Integer) api.json("$.total")).isEqualTo(1);
    }

    // ---------- 统计 ----------

    @Test
    void statsCountsDeductionsAndGroups() throws Exception {
        TestApi api = admin();

        api.get("/api/ledger/stats");
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat(((Number) api.json("$.confirmedCount")).longValue()).isEqualTo(5);
        assertThat(((Number) api.json("$.voidedCount")).longValue()).isEqualTo(1);
        assertThat(((Number) api.json("$.totalDeduction")).doubleValue()).isEqualTo(11.0);
        assertThat(((Number) api.json("$.totalDeductionIncludingVoided")).doubleValue()).isEqualTo(16.0);
        assertThat(((Number) api.json("$.pendingManualCount")).longValue()).isEqualTo(1);
        // 前端依赖字段（spec 修订新增）：证据待补数
        assertThat(((Number) api.json("$.pendingEvidenceCount")).longValue()).isEqualTo(2);

        // byType（非作废）：COMPLIANCE 3 条 7 分、MANAGEMENT 1 条 1 分、SITE 1 条 3 分
        assertThat(((Number) api.json("$.byType.length()")).intValue()).isEqualTo(3);
        assertThat(((Number) api.json("$.byType[0].count")).longValue()).isEqualTo(3);
        assertThat(((Number) api.json("$.byType[0].points")).doubleValue()).isEqualTo(7.0);

        // bySeverity：GENERAL 3 条 4 分
        assertThat(((Number) api.json("$.bySeverity[0].count")).longValue()).isEqualTo(3);
        assertThat(((Number) api.json("$.bySeverity[0].points")).doubleValue()).isEqualTo(4.0);

        // byClause：6.1.1 两条 3 分
        assertThat((String) api.json("$.byClause[0].clauseNo")).isEqualTo("6.1.1");
        assertThat(((Number) api.json("$.byClause[0].count")).longValue()).isEqualTo(2);
        assertThat(((Number) api.json("$.byClause[0].points")).doubleValue()).isEqualTo(3.0);

        // 统计不受 includeVoided 影响：作废始终参与统计
        api.get("/api/ledger/stats?includeVoided=false&projectId=" + project1);
        assertThat(((Number) api.json("$.voidedCount")).longValue()).isEqualTo(1);
        assertThat(((Number) api.json("$.confirmedCount")).longValue()).isEqualTo(4);
        assertThat(((Number) api.json("$.totalDeduction")).doubleValue()).isEqualTo(10.0);
    }

    // ---------- 导出 ----------

    @Test
    void exportReturnsXlsxWithHeadersSanitizedCellsAndAudit() throws Exception {
        TestApi api = admin();

        api.post("/api/ledger/export", java.util.Map.of());
        var response = api.response();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType())
                .startsWith("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        assertThat(response.getHeader("X-Export-Rows")).isEqualTo("5");
        assertThat(response.getHeader("X-Export-Scope")).contains("含作废=否");
        assertThat(response.getHeader("X-Generated-At")).isNotBlank();
        // RFC 5987 中文文件名：filename*=UTF-8''台账-…xlsx（"台账" 编码为 %E5%8F%B0%E8%B4%A6）
        String disposition = response.getHeader("Content-Disposition");
        assertThat(disposition).contains("filename*=UTF-8''").contains("%E5%8F%B0%E8%B4%A6-");

        // 解析工作簿：表头、公式注入防护、数值扣分
        byte[] bytes = response.getContentAsByteArray();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            Sheet sheet = workbook.getSheet("复核台账");
            assertThat(sheet).isNotNull();
            DataFormatter formatter = new DataFormatter();
            Row header = sheet.getRow(0);
            assertThat(formatter.formatCellValue(header.getCell(0))).isEqualTo("状态");
            assertThat(formatter.formatCellValue(header.getCell(12))).isEqualTo("规范描述");
            assertThat(sheet.getLastRowNum()).isEqualTo(5);

            boolean foundInjection = false;
            int fireRows = 0;
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                String ruleCode = formatter.formatCellValue(row.getCell(8));
                if ("'=SUM(A1)".equals(ruleCode)) {
                    foundInjection = true;
                }
                String status = formatter.formatCellValue(row.getCell(0));
                assertThat(status).isEqualTo("已确认");
                // 作废行默认不导出
                assertThat(status).isNotEqualTo("已作废（不计分）");
                // 文本单元格不做灰底（灰底留给作废行）
                assertThat(row.getCell(0).getCellStyle().getFillPattern())
                        .isNotEqualTo(FillPatternType.SOLID_FOREGROUND);
                if ("R-FIRE-001".equals(formatter.formatCellValue(row.getCell(8)))) {
                    fireRows++;
                }
            }
            assertThat(foundInjection).as("公式注入样本应被前置单引号").isTrue();
            assertThat(fireRows).as("R-FIRE-001 数据行（2 分与 1 分）").isEqualTo(2);
        }

        // 含作废导出：作废行状态列标注 + 灰色底纹
        api.post("/api/ledger/export", java.util.Map.of("includeVoided", true));
        assertThat(api.response().getHeader("X-Export-Rows")).isEqualTo("6");
        try (XSSFWorkbook workbook = new XSSFWorkbook(
                new ByteArrayInputStream(api.response().getContentAsByteArray()))) {
            Sheet sheet = workbook.getSheet("复核台账");
            DataFormatter formatter = new DataFormatter();
            Row voidedRow = null;
            for (int r = 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if ("已作废（不计分）".equals(formatter.formatCellValue(row.getCell(0)))) {
                    voidedRow = row;
                }
            }
            assertThat(voidedRow).as("作废行应出现在含作废导出中").isNotNull();
            assertThat(voidedRow.getCell(0).getCellStyle().getFillPattern())
                    .isEqualTo(FillPatternType.SOLID_FOREGROUND);
            assertThat(formatter.formatCellValue(voidedRow.getCell(9))).isEqualTo("5");
        }

        // 审计 LEDGER_EXPORTED（导出不落幂等表，仅审计——偏差已裁决）
        Long audits = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_event WHERE event_type = 'LEDGER_EXPORTED'", Long.class);
        assertThat(audits).isEqualTo(2);
    }

    // ---------- 导出行数上限（可配置 sae.ledger.export-max-rows，见 LedgerExportLimitIT） ----------

    // ---------- 入参校验 ----------

    @Test
    void invalidFiltersAreRejectedWithLedger1001() throws Exception {
        TestApi api = admin();

        api.get("/api/ledger?severity=WRONG");
        assertProblem(api, 400, "SAE-LEDGER-1001");
        api.get("/api/ledger?from=2026-13-01");
        assertProblem(api, 400, "SAE-LEDGER-1001");
        api.get("/api/ledger?from=2026-12-31&to=2026-12-01");
        assertProblem(api, 400, "SAE-LEDGER-1001");
        api.get("/api/ledger?projectId=abc");
        assertProblem(api, 400, "SAE-LEDGER-1001");
        api.get("/api/ledger?pageSize=51");
        assertProblem(api, 400, "SAE-SYS-1001");

        api.post("/api/ledger/export", java.util.Map.of("severity", "WRONG"));
        assertProblem(api, 400, "SAE-LEDGER-1001");
    }

    // ---------- 权限 ----------

    @Test
    void anonymousRequestsAre401() throws Exception {
        TestApi anonymous = newApi();
        anonymous.get("/api/ledger");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");

        anonymous.get("/api/ledger/stats");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");

        anonymous.post("/api/ledger/export", java.util.Map.of());
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }

    private TestApi admin() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        return api;
    }
}
