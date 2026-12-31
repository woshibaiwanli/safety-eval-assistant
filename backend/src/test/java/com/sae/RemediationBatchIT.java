package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.AiPurpose;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.api.F2InterpretResult;
import com.sae.ai.api.F3ExtractCommand;
import com.sae.ai.api.F3ExtractResult;
import com.sae.ai.api.F4Measure;
import com.sae.ai.api.F4RemediateCommand;
import com.sae.ai.api.F4RemediateResult;
import com.sae.ai.app.AiInvocationService;
import com.sae.remediation.infra.RemediationBatchXlsxWriter;
import com.sae.support.TestApi;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 批量整改集成测试（m6-spec §5 全部 8 条）：
 * 预览校验（3 OK/2 ERROR/estimatedCalls=6）、提交幂等、PARTIAL 执行与结果摘要、
 * 错误报告/结果导出、修正后重传只生成缺失方案、行级重试（单行/批量）、并发上限、权限。
 */
class RemediationBatchIT extends IssueItSupport {

    private static final String PRESSURE_INPUT = "风机机舱里有两具灭火器好久没检查了，压力表超压了。";
    private static final String MISSING_ISSUE_ID = "999999";

    // ------------------------------------------------------------------ 测试用 AiGateway：可控失败/闸门

    /** 行失败/闸门控制器（静态，便于 handler 线程与测试线程通信）。 */
    static final class BatchAiControl {
        /** 让指定 issueRef（形如 ISSUE-12）的 F4 生成失败（模拟 AI 行级失败，可重试消除）。 */
        static final Set<String> failRefs = ConcurrentHashMap.newKeySet();
        /** 闸门：>0 时 remediateF4 阻塞直到放行（构造稳定 RUNNING 的批量任务，测并发上限）。 */
        static volatile CountDownLatch gate = new CountDownLatch(0);

        static void reset() {
            failRefs.clear();
            gate = new CountDownLatch(0);
        }

        static void armGate(int parties) {
            gate = new CountDownLatch(parties);
        }

        static void openGate() {
            gate.countDown();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class BatchAiTestConfig {
        @Bean
        @Primary
        AiGateway batchTestAiGateway(AiInvocationService delegate) {
            return new AiGateway() {
                @Override
                public String embeddingModelId() {
                    return delegate.embeddingModelId();
                }

                @Override
                public String chatModelId() {
                    return delegate.chatModelId();
                }

                @Override
                public String mode() {
                    return delegate.mode();
                }

                @Override
                public int dailyCallLimit() {
                    return delegate.dailyCallLimit();
                }

                @Override
                public long usedCallsToday() {
                    return delegate.usedCallsToday();
                }

                @Override
                public EmbedResult embed(EmbedCommand command) {
                    return delegate.embed(command);
                }

                @Override
                public F1RerankResult rerankF1(F1RerankCommand command) {
                    return delegate.rerankF1(command);
                }

                @Override
                public F2InterpretResult interpretF2(F2InterpretCommand command) {
                    return delegate.interpretF2(command);
                }

                @Override
                public F3ExtractResult extractF3(F3ExtractCommand command) {
                    return delegate.extractF3(command);
                }

                @Override
                public F4RemediateResult remediateF4(F4RemediateCommand command) {
                    // 闸门：构造稳定的 RUNNING（并发上限用例）
                    try {
                        if (!BatchAiControl.gate.await(20, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("测试闸门等待超时");
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("测试闸门被中断");
                    }
                    if (BatchAiControl.failRefs.contains(command.issueRef())) {
                        // 模拟 AI 行级失败（degradeReason → 行记 FAILED，不中断其它行）
                        return new F4RemediateResult(false, null, "", "", "stub-test",
                                List.<F4Measure>of(), List.<F4Measure>of(), List.<F4Measure>of(), "LOW",
                                List.of(), AiDegradeReason.AI_OUTPUT_INVALID, 0, 0, 0, false);
                    }
                    return delegate.remediateF4(command);
                }

                @Override
                public com.sae.ai.api.AgentChatResult agentChat(com.sae.ai.api.AgentChatCommand command) {
                    // 批量整改用例不涉及 Agent 对话：直接委托真实网关
                    return delegate.agentChat(command);
                }

                @Override
                public String recordSkipped(AiPurpose purpose, Long actorId, String requestExcerpt, String reason) {
                    return delegate.recordSkipped(purpose, actorId, requestExcerpt, reason);
                }
            };
        }
    }

    @BeforeEach
    void resetAiControl() {
        BatchAiControl.reset();
    }

    @AfterEach
    void releaseGate() {
        BatchAiControl.openGate();
    }

    // ------------------------------------------------------------------ 用例 1：预览校验 + 提交拦截 + 模板/docx

    @Test
    void 预览校验错误行与提交拦截() throws Exception {
        initDemo();
        TestApi admin = admin();
        long ok1 = createConfirmedIssue(admin);
        long ok2 = createConfirmedIssue(admin);
        long ok3 = createConfirmedIssue(admin);
        long unconfirmed = createUnconfirmedIssue(admin);

        // 模板下载：200 + xlsx
        admin.get("/api/remediations/batch/template");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat(admin.response().getContentType()).contains("spreadsheetml");

        // 5 行文件：1 不存在 + 1 未确认 + 3 合法
        long fileId = uploadBatchFile(admin, batchRows(
                new String[]{MISSING_ISSUE_ID, "", "", ""},
                new String[]{String.valueOf(unconfirmed), "", "", ""},
                new String[]{String.valueOf(ok1), "机舱已复检", "", ""},
                new String[]{String.valueOf(ok2), "", "安全保卫部", ""},
                new String[]{String.valueOf(ok3), "", "", "3 个工作日"}));

        admin.post("/api/remediations/batch/preview", Map.of("fileId", String.valueOf(fileId)));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.format")).isEqualTo("XLSX");
        assertThat((Integer) admin.json("$.totalRows")).isEqualTo(5);
        assertThat((Integer) admin.json("$.validRows")).isEqualTo(3);
        assertThat((Integer) admin.json("$.invalidRows")).isEqualTo(2);
        assertThat(((Number) admin.json("$.estimatedCalls")).longValue()).isEqualTo(6L);
        assertThat((Boolean) admin.json("$.budget.enough")).isTrue();
        assertThat((String) admin.json("$.rows[0].status")).isEqualTo("ERROR");
        assertThat((String) admin.json("$.rows[0].errors[0].column")).isEqualTo("问题单ID");
        assertThat((String) admin.json("$.rows[0].errors[0].reason")).contains("问题单不存在");
        assertThat((String) admin.json("$.rows[1].status")).isEqualTo("ERROR");
        assertThat((String) admin.json("$.rows[1].errors[0].reason")).contains("未确认");
        assertThat((String) admin.json("$.rows[2].status")).isEqualTo("OK");
        assertThat((String) admin.json("$.rows[2].issueState")).isEqualTo("CONFIRMED");

        // 存在 ERROR 行的提交 → 400 SAE-REM-1003
        postWithHeader(admin, "/api/remediations/batch", Map.of("fileId", String.valueOf(fileId)),
                "Idempotency-Key", "k-reject");
        assertProblem(admin, 400, "SAE-REM-1003");
        assertThat(admin.body()).contains("无法处理的行");

        // 缺 Idempotency-Key → 400 SAE-REM-1001
        admin.post("/api/remediations/batch", Map.of("fileId", String.valueOf(fileId)));
        assertProblem(admin, 400, "SAE-REM-1001");

        // docx 约定模板：2 有效段 + 1 无关键字段 → 1 OK + warnings
        byte[] docx = docx(
                "问题单ID：" + ok1 + "；补充说明：docx 导入",
                "与问题单无关的段落",
                "问题单ID：" + ok2);
        long docxFileId = uploadBatchDocx(admin, docx);
        admin.post("/api/remediations/batch/preview", Map.of("fileId", String.valueOf(docxFileId)));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.format")).isEqualTo("DOCX");
        assertThat((Integer) admin.json("$.validRows")).isEqualTo(2);
        assertThat((List<String>) admin.json("$.warnings")).hasSize(1);
        assertThat(((List<?>) admin.json("$.warnings")).get(0).toString()).contains("无法识别");
    }

    // ------------------------------------------------------------------ 用例 2+3+4：提交执行 PARTIAL / 幂等 / 报告导出

    @Test
    void 提交执行部分失败幂等与报告导出() throws Exception {
        initDemo();
        TestApi admin = admin();
        List<Long> issues = List.of(createConfirmedIssue(admin), createConfirmedIssue(admin),
                createConfirmedIssue(admin), createConfirmedIssue(admin), createConfirmedIssue(admin));
        // 行级 AI 失败注入：前两行失败
        BatchAiControl.failRefs.add("ISSUE-" + issues.get(0));
        BatchAiControl.failRefs.add("ISSUE-" + issues.get(1));

        long fileId = uploadBatchFile(admin, issues.stream()
                .map(id -> new String[]{String.valueOf(id), "", "", ""}).toArray(String[][]::new));
        admin.post("/api/remediations/batch/preview", Map.of("fileId", String.valueOf(fileId)));
        assertThat((Integer) admin.json("$.validRows")).isEqualTo(5);

        // 提交 → 202 → PARTIAL
        String jobId = submitBatch(admin, "k1", fileId);
        assertThat(admin.response().getStatus()).isEqualTo(202);
        assertThat((String) admin.json("$.type")).isEqualTo("REMEDIATION_BATCH");
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("PARTIAL");
        assertThat((Integer) admin.json("$.result.succeeded")).isEqualTo(3);
        assertThat((Integer) admin.json("$.result.failed")).isEqualTo(2);
        assertThat((Integer) admin.json("$.result.skipped")).isEqualTo(0);
        assertThat((Integer) admin.json("$.result.total")).isEqualTo(5);
        assertThat((Integer) admin.json("$.progressDone")).isEqualTo(5);
        assertThat((Integer) admin.json("$.progressTotal")).isEqualTo(5);
        // 3 个 LIVE 方案已建
        assertThat(countRemediations()).isEqualTo(3);
        // 审计 REMEDIATION_BATCH_SUBMITTED
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'REMEDIATION_BATCH_SUBMITTED'"
                + " AND target_id = ?", jobId)).isEqualTo(1);
        // job_item 5 行：3 成功 2 失败，载荷含原始内容
        assertThat(count("SELECT count(*) FROM job_item WHERE job_id = ? AND state = 'SUCCEEDED'",
                Long.valueOf(jobId))).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM job_item WHERE job_id = ? AND state = 'FAILED'",
                Long.valueOf(jobId))).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM job_item WHERE job_id = ?"
                + " AND result->>'rawContent' IS NOT NULL", Long.valueOf(jobId))).isEqualTo(5);

        // 同 key 再次提交 → 返回同一 job（202，不新建）
        String replayed = submitBatch(admin, "k1", fileId);
        assertThat(admin.response().getStatus()).isEqualTo(202);
        assertThat(replayed).isEqualTo(jobId);
        assertThat(count("SELECT count(*) FROM job WHERE job_type = 'REMEDIATION_BATCH'")).isEqualTo(1);

        // 错误报告：200 xlsx，2 行错误（行号/列名/原因/原始内容）
        admin.get("/api/remediations/batch/" + jobId + "/error-report");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        byte[] errorXlsx = admin.response().getContentAsByteArray();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(errorXlsx))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(2); // 表头 + 2 行错误
            Row firstError = sheet.getRow(1);
            assertThat(firstError.getCell(0).getStringCellValue()).isEqualTo("2"); // Excel 行号
            assertThat(firstError.getCell(1).getStringCellValue()).isEqualTo("-");
            assertThat(firstError.getCell(2).getStringCellValue()).contains("AI");
        }

        // 结果导出：200 xlsx，5 行
        admin.get("/api/remediations/batch/" + jobId + "/result-export");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        try (XSSFWorkbook workbook = new XSSFWorkbook(
                new ByteArrayInputStream(admin.response().getContentAsByteArray()))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(5);
        }
    }

    // ------------------------------------------------------------------ 用例 5：修正后仅重传错误行 → 只生成缺失 2 个

    @Test
    void 修正后重传只生成缺失方案() throws Exception {
        initDemo();
        TestApi admin = admin();
        List<Long> issues = List.of(createConfirmedIssue(admin), createConfirmedIssue(admin),
                createConfirmedIssue(admin), createConfirmedIssue(admin), createConfirmedIssue(admin));
        BatchAiControl.failRefs.add("ISSUE-" + issues.get(0));
        BatchAiControl.failRefs.add("ISSUE-" + issues.get(1));

        long fileId = uploadBatchFile(admin, issues.stream()
                .map(id -> new String[]{String.valueOf(id), "", "", ""}).toArray(String[][]::new));
        String jobId = submitBatch(admin, "k-fix-1", fileId);
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("PARTIAL");
        assertThat(countRemediations()).isEqualTo(3);

        // 修正：消除 AI 失败注入后用新 key 重传同一份文件
        BatchAiControl.failRefs.clear();
        admin.post("/api/remediations/batch/preview", Map.of("fileId", String.valueOf(fileId)));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.validRows")).isEqualTo(5); // 2 OK + 3 SKIP（已有方案）
        assertThat((Integer) admin.json("$.invalidRows")).isZero();

        String jobId2 = submitBatch(admin, "k-fix-2", fileId);
        assertThat(awaitJob(admin, jobId2, 30_000)).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.result.succeeded")).isEqualTo(2);
        assertThat((Integer) admin.json("$.result.skipped")).isEqualTo(3);
        assertThat((Integer) admin.json("$.result.failed")).isZero();
        // 只生成缺失的 2 个，原 3 个不重复（总数 5）
        assertThat(countRemediations()).isEqualTo(5);
        // 每个问题单只有 1 个方案
        for (Long id : issues) {
            assertThat(count("SELECT count(*) FROM remediation WHERE issue_id = ? AND deleted_at IS NULL", id))
                    .isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ 用例 6：行级重试（单行 + 批量 + 约束）

    @Test
    void 行级重试与约束() throws Exception {
        initDemo();
        TestApi admin = admin();
        long issueA = createConfirmedIssue(admin);
        long issueB = createConfirmedIssue(admin);
        BatchAiControl.failRefs.add("ISSUE-" + issueA);

        long fileId = uploadBatchFile(admin, new String[][]{
                {String.valueOf(issueA), "", "", ""},
                {String.valueOf(issueB), "", "", ""}});
        String jobId = submitBatch(admin, "k-retry", fileId);
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("PARTIAL");
        assertThat(countRemediations()).isEqualTo(1); // B 成功

        Long failedItemId = jdbcTemplate.queryForObject(
                "SELECT id FROM job_item WHERE job_id = ? AND state = 'FAILED'", Long.class, Long.valueOf(jobId));
        assertThat(failedItemId).isNotNull();

        // 已消耗 1 次 attempt：把 attempt 提到上限，验证 SAE-JOB-2004
        jdbcTemplate.update("UPDATE job SET attempt = 3 WHERE id = ?", Long.valueOf(jobId));
        admin.post("/api/jobs/" + jobId + "/items/" + failedItemId + "/retry", Map.of());
        assertProblem(admin, 400, "SAE-JOB-2004");
        jdbcTemplate.update("UPDATE job SET attempt = 1 WHERE id = ?", Long.valueOf(jobId));

        // 成功行重试 → 409 SAE-JOB-2003
        Long okItemId = jdbcTemplate.queryForObject(
                "SELECT id FROM job_item WHERE job_id = ? AND state = 'SUCCEEDED'", Long.class, Long.valueOf(jobId));
        assertThat(okItemId).isNotNull();
        admin.post("/api/jobs/" + jobId + "/items/" + okItemId + "/retry", Map.of());
        assertProblem(admin, 409, "SAE-JOB-2003");

        // 修复失败注入 → 单行重试 → 202 → job 回 RUNNING 最终 SUCCEEDED
        BatchAiControl.failRefs.clear();
        admin.post("/api/jobs/" + jobId + "/items/" + failedItemId + "/retry", Map.of());
        assertThat(admin.response().getStatus()).isEqualTo(202);
        assertThat((String) admin.json("$.jobId")).isEqualTo(jobId);
        assertThat((String) admin.json("$.itemId")).isEqualTo(String.valueOf(failedItemId));
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.result.succeeded")).isEqualTo(2);
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(2);
        assertThat(countRemediations()).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM job_item WHERE job_id = ? AND state = 'SUCCEEDED'", Long.valueOf(jobId)))
                .isEqualTo(2);

        // 批量重试端点：无可重试行 → 409
        admin.post("/api/jobs/" + jobId + "/items/retry", Map.of("onlyFailed", true));
        assertProblem(admin, 409, "SAE-JOB-2003");
    }

    // ------------------------------------------------------------------ 用例 7：并发上限 + 批量重试

    @Test
    void 并发上限与批量行级重试() throws Exception {
        initDemo();
        TestApi admin = admin();
        // ① 闸门占住两个 RUNNING 批量任务 → 第三个提交 400 SAE-REM-1004
        //（latch(1)：两个 handler 各自 await 同一闸门，openGate 一次全部放行；后续调用立即通过）
        long issueA = createConfirmedIssue(admin);
        long issueB = createConfirmedIssue(admin);
        long issueC = createConfirmedIssue(admin);
        BatchAiControl.armGate(1);
        long fileA = uploadBatchFile(admin, new String[][]{{String.valueOf(issueA), "", "", ""}});
        long fileB = uploadBatchFile(admin, new String[][]{{String.valueOf(issueB), "", "", ""}});
        long fileC = uploadBatchFile(admin, new String[][]{{String.valueOf(issueC), "", "", ""}});
        String jobA = submitBatch(admin, "k-run-a", fileA);
        String jobB = submitBatch(admin, "k-run-b", fileB);
        awaitRunningRemediationJobs(2);
        // 第三个提交 → 400 SAE-REM-1004（并发上限）
        postWithHeader(admin, "/api/remediations/batch", Map.of("fileId", String.valueOf(fileC)),
                "Idempotency-Key", "k-run-c");
        assertProblem(admin, 400, "SAE-REM-1004");
        assertThat(count("SELECT count(*) FROM job WHERE idempotency_key LIKE 'REM_BATCH:%k-run-c'")).isZero();
        BatchAiControl.openGate();
        assertThat(awaitJob(admin, jobA, 30_000)).isEqualTo("SUCCEEDED");
        assertThat(awaitJob(admin, jobB, 30_000)).isEqualTo("SUCCEEDED");

        // ② 批量重试端点：构造 PARTIAL（1 失败）→ onlyFailed=true 重置全部失败行 → SUCCEEDED
        BatchAiControl.failRefs.add("ISSUE-" + issueC);
        String jobD = submitBatch(admin, "k-run-d", fileC);
        assertThat(awaitJob(admin, jobD, 30_000)).isEqualTo("FAILED"); // 单行任务全部失败 → FAILED
        assertThat(count("SELECT count(*) FROM job_item WHERE job_id = ? AND state = 'FAILED'",
                Long.valueOf(jobD))).isEqualTo(1);
        BatchAiControl.failRefs.clear();
        admin.post("/api/jobs/" + jobD + "/items/retry", Map.of("onlyFailed", true));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        assertThat((Integer) admin.json("$.resetCount")).isEqualTo(1);
        assertThat((Object) admin.json("$.itemId")).isNull();
        assertThat(awaitJob(admin, jobD, 30_000)).isEqualTo("SUCCEEDED");
        assertThat(countRemediations()).isEqualTo(3);
    }

    // ------------------------------------------------------------------ 用例 8：权限

    @Test
    void 权限与归属() throws Exception {
        initDemo();
        TestApi admin = admin();
        TestApi assessor = assessor();

        // ASSESSOR 可上传 REMEDIATION_BATCH（201）
        long ownFile = uploadBatchFile(assessor, new String[][]{{"1", "", "", ""}});
        assertThat(assessor.response().getStatus()).isEqualTo(201);

        long issueId = createConfirmedIssue(admin);
        long adminFile = uploadBatchFile(admin, new String[][]{{String.valueOf(issueId), "", "", ""}});
        String jobId = submitBatch(admin, "k-perm", adminFile);
        assertThat(awaitJob(admin, jobId, 30_000)).isEqualTo("SUCCEEDED");

        // 他人 job 的 error-report/result-export → 404
        assessor.get("/api/remediations/batch/" + jobId + "/error-report");
        assertProblem(assessor, 404, "SAE-JOB-2002");
        assessor.get("/api/remediations/batch/" + jobId + "/result-export");
        assertProblem(assessor, 404, "SAE-JOB-2002");
        // 他人文件 preview → 404 SAE-FILE-2001
        assessor.post("/api/remediations/batch/preview", Map.of("fileId", String.valueOf(adminFile)));
        assertProblem(assessor, 404, "SAE-FILE-2001");
        // 未登录 → 401
        TestApi anonymous = newApi();
        anonymous.get("/api/remediations/batch/" + jobId + "/error-report");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
        anonymous.post("/api/remediations/batch/preview", Map.of("fileId", "1"));
        assertProblem(anonymous, 401, "SAE-AUTH-3001");

        // 无失败行的任务 error-report → 404 SAE-REM-2001
        admin.get("/api/remediations/batch/" + jobId + "/error-report");
        assertProblem(admin, 404, "SAE-REM-2001");
        // 非 REMEDIATION_BATCH 任务 → 404 SAE-REM-2001
        String otherJob = submitJobDirect();
        admin.get("/api/remediations/batch/" + otherJob + "/result-export");
        assertProblem(admin, 404, "SAE-REM-2001");
    }

    // ------------------------------------------------------------------ 辅助

    private void initDemo() throws Exception {
        TestApi admin = admin();
        importDemo(admin);
        clauseIdByNo("SYN-LXFD-04-001");
        ruleIdByCode("R-FIRE-001");
    }

    private long createIssue(TestApi api) throws Exception {
        api.post("/api/issues", Map.of("projectId", String.valueOf(demoProjectId()), "inputText", PRESSURE_INPUT));
        if (api.response().getStatus() != 201) {
            throw new AssertionError("创建问题单失败 status=" + api.response().getStatus() + " body=" + api.body());
        }
        return Long.parseLong(JsonPath.read(api.body(), "$.issueId").toString());
    }

    private long demoProjectId() {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM project WHERE code = ? AND deleted_at IS NULL LIMIT 1", Long.class, DEMO_PROJECT_CODE);
    }

    /** 全流程创建已确认问题单（extract → 补时间 → 挂 R-FIRE-001/数量 2 → CALCULATED → submit-review → confirm）。 */
    private long createConfirmedIssue(TestApi api) throws Exception {
        long id = createIssue(api);
        api.post("/api/issues/" + id + "/extract", null);
        api.post("/api/issues/" + id + "/supplement",
                Map.of("answers", List.of(Map.of("field", "time", "value", "2026-06-01"))));
        int v = ((Number) api.json("$.version")).intValue();
        api.patch("/api/issues/" + id,
                Map.of("clauseId", String.valueOf(clauseIdByNo("SYN-LXFD-04-001")),
                        "ruleId", String.valueOf(ruleIdByCode("R-FIRE-001")),
                        "quantity", 2, "unit", "具"), v);
        assertThat((String) api.json("$.pointsState")).isEqualTo("CALCULATED");
        api.post("/api/issues/" + id + "/submit-review", null);
        assertThat((String) api.json("$.state")).isEqualTo("PENDING_REVIEW");
        postWithHeader(api, "/api/issues/" + id + "/confirm", null, "Idempotency-Key",
                UUID.randomUUID().toString());
        assertThat((String) api.json("$.state")).isEqualTo("CONFIRMED");
        return id;
    }

    /** 创建未走完复核流程的问题单（CALCULATED 但未 submit-review/confirm → 批量行级 ERROR）。 */
    private long createUnconfirmedIssue(TestApi api) throws Exception {
        long id = createIssue(api);
        api.post("/api/issues/" + id + "/extract", null);
        api.post("/api/issues/" + id + "/supplement",
                Map.of("answers", List.of(Map.of("field", "time", "value", "2026-06-01"))));
        int v = ((Number) api.json("$.version")).intValue();
        api.patch("/api/issues/" + id,
                Map.of("clauseId", String.valueOf(clauseIdByNo("SYN-LXFD-04-001")),
                        "ruleId", String.valueOf(ruleIdByCode("R-FIRE-001")),
                        "quantity", 2, "unit", "具"), v);
        return id;
    }

    private static String[][] batchRows(String[]... rows) {
        return rows;
    }

    private long uploadBatchFile(TestApi api, String[][] rows) throws Exception {
        return upload(api, "batch.xlsx", xlsxBytes(rows));
    }

    private long uploadBatchDocx(TestApi api, byte[] bytes) throws Exception {
        return upload(api, "batch.docx", bytes);
    }

    private long upload(TestApi api, String filename, byte[] bytes) throws Exception {
        api.multipart("/api/files", "REMEDIATION_BATCH", filename,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes);
        if (api.response().getStatus() != 201) {
            throw new AssertionError("上传批量文件失败 status=" + api.response().getStatus() + " body=" + api.body());
        }
        return Long.parseLong(api.json("$.fileId"));
    }

    private String submitBatch(TestApi api, String key, long fileId) throws Exception {
        postWithHeader(api, "/api/remediations/batch", Map.of("fileId", String.valueOf(fileId)),
                "Idempotency-Key", key);
        return api.json("$.jobId");
    }

    /** 直接经 JobService 提交一个非批量任务（权限用例的“非 REMEDIATION_BATCH 任务”）。 */
    @org.springframework.beans.factory.annotation.Autowired
    private com.sae.batch.api.JobService jobService;

    private String submitJobDirect() {
        return jobService.submit("KB_REINDEX", Map.of("versionId", "0"), null,
                new com.sae.auth.api.CurrentUser("1", "admin", "系统管理员", List.of("ADMIN"), false, 0)).jobId();
    }

    private void awaitRunningRemediationJobs(int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            Integer running = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM job WHERE job_type = 'REMEDIATION_BATCH' AND state = 'RUNNING'",
                    Integer.class);
            if (running != null && running >= expected) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("等待 " + expected + " 个批量任务进入 RUNNING 超时");
    }

    private long countRemediations() {
        Long n = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM remediation WHERE deleted_at IS NULL AND mode = 'LIVE'", Long.class);
        return n == null ? 0 : n;
    }

    private long count(String sql, Object... args) {
        Long n = jdbcTemplate.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    // ------------------------------------------------------------------ xlsx/docx 夹具

    private static byte[] xlsxBytes(String[][] rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("批量整改导入");
            String[] headers = RemediationBatchXlsxWriter.TEMPLATE_HEADERS;
            Row headerRow = sheet.createRow(0);
            for (int c = 0; c < headers.length; c++) {
                headerRow.createCell(c).setCellValue(headers[c]);
            }
            for (int r = 0; r < rows.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < rows[r].length; c++) {
                    row.createCell(c).setCellValue(rows[r][c]);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("生成测试 xlsx 失败", ex);
        }
    }

    private static byte[] docx(String... paragraphs) {
        try (org.apache.poi.xwpf.usermodel.XWPFDocument document = new org.apache.poi.xwpf.usermodel.XWPFDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            for (String text : paragraphs) {
                org.apache.poi.xwpf.usermodel.XWPFParagraph p = document.createParagraph();
                p.createRun().setText(text);
            }
            document.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("生成测试 docx 失败", ex);
        }
    }
}
