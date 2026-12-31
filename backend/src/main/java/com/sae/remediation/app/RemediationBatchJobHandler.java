package com.sae.remediation.app;

import com.sae.batch.api.JobContext;
import com.sae.batch.api.JobHandler;
import com.sae.batch.api.JobItemService;
import com.sae.batch.api.JobItemView;
import com.sae.batch.api.JobPermanentException;
import com.sae.common.domain.ApiException;
import com.sae.file.api.FileMeta;
import com.sae.file.api.FileService;
import com.sae.issue.api.IssueReadPort;
import com.sae.issue.api.IssueReadPort.IssueFacts;
import com.sae.remediation.app.RemediationAppService.GenerateCommand;
import com.sae.remediation.domain.RemediationRowValidator;
import com.sae.remediation.domain.RemediationRowValidator.Verdict;
import com.sae.remediation.infra.BatchFileParser;
import com.sae.remediation.infra.BatchFileParser.BatchRow;
import com.sae.remediation.infra.BatchFileParser.ParsedFile;
import com.sae.remediation.infra.RemediationRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 批量整改任务处理器（M6 F4-2，jobType=REMEDIATION_BATCH；m6-spec §1 步骤 4）：
 *
 * <ol>
 *   <li>领取 payload → 重新解析原始文件（解析失败 → {@link JobPermanentException} SAE-REM-1005，
 *       不浪费任务级重试）；</li>
 *   <li>逐行处理（每行一个短事务——AI 调用在事务外，remediation + v1 + 审计 + 行收尾写在一个事务里）：
 *       行校验（CONFIRMED / 归属 / 既有方案）→ {@code remediateF4} → 建 remediation（LIVE）+ 审计
 *       REMEDIATION_GENERATED → {@code ctx.advance(1)}；行失败记 FAILED 不中断其它行；
 *       已有方案 → SKIP（直接推进，不计失败）；</li>
 *   <li><b>行级重试兼容</b>：job_item 首跑由本处理器逐行创建（幂等 ensureRow）；重试跑时只处理
 *       state ∈ {PENDING}（及 RUNNING 残留）的行，SUCCEEDED 行保留且不重复计数/不重复生成——
 *       行级重试端点把失败行重置为 PENDING 并把任务退回 PENDING，worker 重新领取后走本逻辑；</li>
 *   <li>收尾：result = {succeeded, failed, skipped, total}；部分失败 → ctx.markPartial()（PARTIAL）；
 *       全部失败 → 抛 {@link JobPermanentException}（FAILED）；取消感知在行间安全点（已完成行保留）。</li>
 * </ol>
 *
 * <p>job_item 列映射（V7 现有结构，不加列）：row_no=行号；ref_type=ISSUE、ref_id=问题单ID；
 * error_code/error_message=行错误；result jsonb = 行载荷（payload.{rowNo,issueId,supplement,ownerOverride,
 * deadlineOverride,rawContent}）+ 行结果（remediationId/version）+ 失败列名（errorColumn）。</p>
 */
@Component
public class RemediationBatchJobHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(RemediationBatchJobHandler.class);

    private static final String STATE_SUCCEEDED = "SUCCEEDED";
    private static final String STATE_FAILED = "FAILED";
    private static final String STATE_SKIPPED = "SKIPPED";

    private final FileService fileService;
    private final IssueReadPort issuePort;
    private final RemediationAppService remediationApp;
    private final RemediationRepository remediations;
    private final JobItemService jobItems;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public RemediationBatchJobHandler(FileService fileService, IssueReadPort issuePort,
                                      RemediationAppService remediationApp, RemediationRepository remediations,
                                      JobItemService jobItems, ObjectMapper objectMapper,
                                      TransactionTemplate transactionTemplate) {
        this.fileService = fileService;
        this.issuePort = issuePort;
        this.remediationApp = remediationApp;
        this.remediations = remediations;
        this.jobItems = jobItems;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
    }

    @Override
    public String jobType() {
        return "REMEDIATION_BATCH";
    }

    @Override
    public void handle(JobContext ctx) {
        // ① 领取 payload：fileId 缺失属任务构造缺陷，永久失败
        Long fileId = ctx.payloadLong("fileId");
        if (fileId == null) {
            throw new JobPermanentException("SAE-REM-1005", "任务缺少文件参数（fileId），无法执行批量整改");
        }
        long submitterUserId = orZero(ctx.payloadLong("submitterUserId"));
        boolean submitterIsAdmin = Boolean.TRUE.equals(ctx.payload().get("submitterIsAdmin"));
        String submitterUsername = ctx.payloadString("submitterUsername");

        // ② 重新解析原始文件：文件丢失/损坏 → 任务级永久失败（SAE-REM-1005）
        ParsedFile parsed = parseFile(fileId);
        int total = parsed.rows().size();

        // ③ 逐行建 job_item（幂等：按 row_no 复用已有行，行级重试跑时保留既有状态与载荷）
        JobItemView[] items = new JobItemView[total];
        int alreadySucceeded = 0;
        for (int i = 0; i < total; i++) {
            BatchRow row = parsed.rows().get(i);
            items[i] = jobItems.ensureRow(ctx.jobId(), i + 1, row.rowNo(), "ISSUE", row.issueIdText(),
                    payloadJson(row));
            if (STATE_SUCCEEDED.equals(items[i].state())) {
                alreadySucceeded++;
            }
        }
        ctx.progressTotal(total);
        // 进度基线 = 已成功行数（重试跑时不回退、不超界）
        ctx.progressDone(alreadySucceeded);

        // ④ 逐行处理（行间安全点感知取消；每行一个短事务）
        int succeeded = alreadySucceeded;
        int failed = 0;
        int skipped = 0;
        for (int i = 0; i < total; i++) {
            BatchRow row = parsed.rows().get(i);
            JobItemView item = items[i];
            if (STATE_SUCCEEDED.equals(item.state())) {
                continue; // 已成功行保留：不重复处理也不重复计数
            }
            if (ctx.cancelRequested()) {
                // 协作取消：在行边界安全点停下，剩余行保持 PENDING（已完成行保留），worker 收敛 CANCELLED
                log.info("批量整改任务在行 {} 处响应取消，jobId={}", row.rowNo(), ctx.jobId());
                break;
            }
            jobItems.markRunning(item.id());
            Outcome outcome = processRow(ctx, item.id(), row, submitterUserId, submitterIsAdmin, submitterUsername);
            switch (outcome.state()) {
                case STATE_SUCCEEDED -> succeeded++;
                case STATE_FAILED -> failed++;
                case STATE_SKIPPED -> skipped++;
                default -> { }
            }
            ctx.advance(1);
        }

        // ⑤ 结果摘要与收尾判定
        ctx.putResult("succeeded", succeeded);
        ctx.putResult("failed", failed);
        ctx.putResult("skipped", skipped);
        ctx.putResult("total", total);
        log.info("批量整改任务执行完成 jobId={}：成功 {} 失败 {} 跳过 {} 总行 {}", ctx.jobId(), succeeded, failed,
                skipped, total);

        if (failed > 0 && succeeded == 0 && skipped == 0) {
            // 全部失败 → FAILED（不标 PARTIAL）
            throw new JobPermanentException("SAE-JOB-4001",
                    "批量整改全部行失败（成功 0，失败 " + failed + "），请下载错误报告排查后重试");
        }
        if (failed > 0) {
            // 部分失败 → PARTIAL（worker 写 PARTIAL 而非 SUCCEEDED）
            ctx.markPartial();
        }
    }

    // ------------------------------------------------------------------ 单行处理

    /** 单行处理结果（state + 行结果 JSON 的补充字段）。 */
    private record Outcome(String state, String errorColumn, String errorCode, String errorMessage,
                           Long remediationId) {
    }

    /**
     * 处理一行：校验（复用 domain 校验器，与预览同口径）→ 既有方案 SKIP → AI 生成 → 短事务写库 + 行收尾。
     * 行内失败只记 FAILED，不抛出（不中断其它行）。
     */
    private Outcome processRow(JobContext ctx, long itemId, BatchRow row, long submitterUserId,
                               boolean submitterIsAdmin, String submitterUsername) {
        // ① 行校验（复用 domain 校验器，与预览同口径；问题单不存在/状态/归属/既有方案）
        Long issueId = parseIssueId(row.issueIdText());
        IssueFacts facts = issueId == null ? null : issuePort.issueFacts(issueId);
        boolean hasActive = facts != null && remediations.existsActiveByIssue(issueId);
        Verdict verdict = RemediationRowValidator.validate(row.issueIdText(),
                facts == null ? null : new RemediationRowValidator.RowIssue(issueId, facts.state(),
                        facts.createdBy(), hasActive),
                submitterUserId, submitterIsAdmin);
        if (RemediationRowValidator.STATUS_ERROR.equals(verdict.status())) {
            RemediationRowValidator.RowError error = verdict.errors().get(0);
            finishFailed(itemId, row, error.column(), null, error.reason());
            return new Outcome(STATE_FAILED, error.column(), null, error.reason(), null);
        }
        if (RemediationRowValidator.STATUS_SKIP.equals(verdict.status())) {
            String reason = verdict.errors().get(0).reason();
            jobItems.finish(itemId, STATE_SKIPPED, null, reason, payloadJson(row));
            return new Outcome(STATE_SKIPPED, "-", null, reason, null);
        }

        // ② AI 生成 + 短事务写库（事务内同时收尾 job_item，行结果与方案写入原子生效）
        try {
            Long remediationId = transactionTemplate.execute(tx -> {
                long id = remediationApp.generate(new GenerateCommand(issueId, submitterUserId,
                        submitterUsername, submitterIsAdmin, RemediationAppService.MODE_LIVE,
                        row.supplement(), row.ownerOverride(), row.deadlineOverride()));
                // 行收尾与方案写入同事务：crash 时两者一起回滚，行保持 RUNNING 由任务级重试兜底
                jobItems.finish(itemId, STATE_SUCCEEDED, null, null, successResultJson(row, id));
                return id;
            });
            return new Outcome(STATE_SUCCEEDED, null, null, null, remediationId);
        } catch (ApiException ex) {
            // REM-2002（生成瞬间被他人先生成）→ 语义为跳过；其余按行失败记录透传错误码
            if (ex.errorCode() == com.sae.common.domain.ErrorCode.REM_2002) {
                String reason = "该问题单已存在整改方案，将跳过";
                jobItems.finish(itemId, STATE_SKIPPED, null, reason, payloadJson(row));
                return new Outcome(STATE_SKIPPED, "-", null, reason, null);
            }
            String message = ex.getMessage() == null ? "生成失败" : ex.getMessage();
            finishFailed(itemId, row, "-", ex.errorCode() == null ? null : ex.errorCode().code(), message);
            return new Outcome(STATE_FAILED, "-", ex.errorCode() == null ? null : ex.errorCode().code(),
                    message, null);
        } catch (RuntimeException ex) {
            // 非业务异常（如 AI 网关底层故障）：按行失败记录，不中断其它行
            log.warn("批量整改行处理异常 jobId={} row={}：{}", ctx.jobId(), row.rowNo(), ex.getMessage());
            String message = "生成失败：" + ex.getClass().getSimpleName();
            finishFailed(itemId, row, "-", null, message);
            return new Outcome(STATE_FAILED, "-", null, message, null);
        }
    }

    /** 行失败收尾：错误列名进 result jsonb（错误报告用），原因进 error_message。 */
    private void finishFailed(long itemId, BatchRow row, String column, String errorCode, String message) {
        Map<String, Object> result = basePayloadMap(row);
        result.put("errorColumn", column);
        jobItems.finish(itemId, STATE_FAILED, errorCode, message, json(result));
    }

    // ------------------------------------------------------------------ 内部

    /** 重新解析原始文件；文件丢失/损坏 → SAE-REM-1005 任务级永久失败。 */
    private ParsedFile parseFile(long fileId) {
        byte[] bytes;
        try {
            bytes = fileService.readBytes(fileId);
        } catch (RuntimeException ex) {
            throw new JobPermanentException("SAE-REM-1005", "原始文件无法读取（可能已被清理）：fileId=" + fileId);
        }
        String extension;
        try {
            FileMeta meta = fileService.require(fileId);
            extension = meta.extension();
        } catch (RuntimeException ex) {
            throw new JobPermanentException("SAE-REM-1005", "原始文件元数据缺失：fileId=" + fileId);
        }
        try {
            return BatchFileParser.parse(extension, bytes);
        } catch (ApiException ex) {
            throw new JobPermanentException("SAE-REM-1005", "原始文件无法解析：" + ex.getMessage());
        }
    }

    /** 行载荷 JSON（result jsonb 的 payload 子对象 + 顶层复用：首插即载荷）。 */
    private String payloadJson(BatchRow row) {
        Map<String, Object> payload = basePayloadMap(row);
        return json(payload);
    }

    private static Map<String, Object> basePayloadMap(BatchRow row) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rowNo", row.rowNo());
        payload.put("issueId", row.issueIdText());
        payload.put("supplement", row.supplement());
        payload.put("ownerOverride", row.ownerOverride());
        payload.put("deadlineOverride", row.deadlineOverride());
        payload.put("rawContent", row.rawContent());
        return payload;
    }

    /** 成功行结果：载荷 + 方案 id/版本。 */
    private String successResultJson(BatchRow row, long remediationId) {
        Map<String, Object> result = basePayloadMap(row);
        result.put("remediationId", remediationId);
        result.put("version", 1);
        return json(result);
    }

    private static Long parseIssueId(String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty() || value.length() > 19) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static long orZero(Long value) {
        return value == null ? 0L : value;
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (RuntimeException ex) {
            return "{}";
        }
    }
}
