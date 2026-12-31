package com.sae.remediation.app;

import com.sae.batch.api.JobItemService;
import com.sae.batch.api.JobItemView;
import com.sae.batch.api.JobService;
import com.sae.batch.api.JobTypes;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;

import com.sae.file.api.FileService;
import com.sae.issue.api.IssueReadPort;
import com.sae.issue.api.IssueReadPort.IssueFacts;
import com.sae.remediation.api.dto.BatchPreviewDto;
import com.sae.remediation.api.dto.BatchPreviewDto.BudgetDto;
import com.sae.remediation.api.dto.BatchPreviewDto.RowDto;
import com.sae.remediation.api.dto.BatchPreviewDto.RowErrorDto;
import com.sae.remediation.domain.RemediationRowValidator;
import com.sae.remediation.domain.RemediationRowValidator.Verdict;
import com.sae.remediation.infra.BatchFileParser;
import com.sae.remediation.infra.BatchFileParser.BatchRow;
import com.sae.remediation.infra.BatchFileParser.ParsedFile;
import com.sae.remediation.infra.RemediationBatchXlsxWriter;
import com.sae.remediation.infra.RemediationBatchXlsxWriter.ErrorReportRow;
import com.sae.remediation.infra.RemediationBatchXlsxWriter.ResultRow;
import com.sae.remediation.infra.RemediationRepository;
import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * F4-2 批量整改用例（m6-spec §1）：模板下载、预览（同步解析+逐行校验，不写库）、提交（幂等/并发/预算三重校验）、
 * 错误报告与结果导出。
 *
 * <p>幂等口径：复用 job 表 idempotency_key（partial unique index + {@link JobService#submit} 既有幂等语义），
 * 不另建 IdempotencyRepository 重放表——同 key 重复提交直接返回同一 job；key 按提交者加作用域前缀防串号。</p>
 *
 * <p>校验顺序（提交）：幂等回放 → 文件可解析 → 行校验（ERROR 行存在 → 400 SAE-REM-1003）→ 当日预算
 * （超 → 400 SAE-AI-4004）→ 并发上限（本人 RUNNING 批量任务 ≥2 → 400 SAE-REM-1004）→ 202 JobDto。</p>
 */
@Service
public class RemediationBatchAppService {

    private static final Logger log = LoggerFactory.getLogger(RemediationBatchAppService.class);

    /** 提交幂等键作用域前缀（防与其他模块/其他用户的 key 串号）。 */
    private static final String IDEMPOTENCY_SCOPE = "REM_BATCH";

    /** 并发上限：单用户同时 RUNNING 的批量整改任务数。 */
    private static final int MAX_RUNNING_BATCHES = 2;

    /** 每行预计 AI 调用次数（F4 主生成 + 结果复核口径，契约预估口径）。 */
    private static final long CALLS_PER_ROW = 2;

    /** 任务终态集合（结果导出前置条件）。 */
    private static final Set<String> TERMINAL_STATES = Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");

    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    /** 导出产物（字节 + RFC 5987 文件名）。 */
    public record ExportResult(byte[] content, String fileName) {
    }

    private final FileService fileService;
    private final IssueReadPort issuePort;
    private final RemediationRepository remediations;
    private final AiGatewayBudget budget;
    private final JobService jobService;
    private final JobItemService jobItems;
    private final ObjectMapper objectMapper;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUserProvider;

    /** 预算预检端口（取 AiGateway 的 dailyCallLimit/usedCallsToday，缩小依赖面便于测试替身）。 */
    public interface AiGatewayBudget {
        int dailyCallLimit();

        long usedCallsToday();
    }

    public RemediationBatchAppService(FileService fileService, IssueReadPort issuePort,
                                      RemediationRepository remediations, AiGatewayBudget budget,
                                      JobService jobService, JobItemService jobItems, ObjectMapper objectMapper,
                                      AuditRecorder audit, CurrentUserProvider currentUserProvider) {
        this.fileService = fileService;
        this.issuePort = issuePort;
        this.remediations = remediations;
        this.budget = budget;
        this.jobService = jobService;
        this.jobItems = jobItems;
        this.objectMapper = objectMapper;
        this.audit = audit;
        this.currentUserProvider = currentUserProvider;
    }

    // ================================================================== 模板

    /** GET /api/remediations/batch/template → xlsx 模板字节。 */
    public byte[] template() {
        currentUserProvider.requireCurrent();
        return RemediationBatchXlsxWriter.template();
    }

    // ================================================================== 预览

    /** POST /api/remediations/batch/preview {fileId} → 同步解析 + 逐行校验（不写库不生成）。 */
    public BatchPreviewDto preview(String fileIdRaw) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = parseUserId(actor);
        long fileId = parseFileId(fileIdRaw);
        ParsedFile parsed = loadAndParse(fileId, actor);
        List<RowDto> rows = new ArrayList<>();
        int okRows = 0;
        int invalidRows = 0;
        boolean submitterIsAdmin = isAdmin(actor);
        for (BatchRow row : parsed.rows()) {
            RowValidation validation = validateRow(row, userId, submitterIsAdmin);
            String status = validation.verdict().status();
            if (RemediationRowValidator.STATUS_OK.equals(status)) {
                okRows++;
            } else if (RemediationRowValidator.STATUS_ERROR.equals(status)) {
                invalidRows++;
            }
            String issueState = validation.facts() == null ? null : validation.facts().state();
            rows.add(toRowDto(row, validation.verdict(), issueState));
        }
        long estimatedCalls = (long) okRows * CALLS_PER_ROW;
        return new BatchPreviewDto(String.valueOf(fileId), parsed.format(), parsed.rows().size(),
                okRows + (parsed.rows().size() - okRows - invalidRows), invalidRows, estimatedCalls,
                budgetOf(estimatedCalls), rows, parsed.warnings());
    }

    // ================================================================== 提交

    /** POST /api/remediations/batch {fileId} + Header Idempotency-Key → 202 JobDto。 */
    public com.sae.batch.api.JobDto submit(String fileIdRaw, String idempotencyKey) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = parseUserId(actor);
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (key.isEmpty()) {
            throw new ApiException(ErrorCode.REM_1001, "缺少 Idempotency-Key 请求头（批量提交必须携带幂等键）",
                    List.of(new FieldErrorItem("Idempotency-Key", null, "不能为空")));
        }
        long fileId = parseFileId(fileIdRaw);
        String scopedKey = IDEMPOTENCY_SCOPE + ":u" + userId + ":" + key;

        // ① 幂等回放：同 key 直接返回已有任务，不再做行校验/预算/并发检查
        var replayed = jobService.findByIdempotencyKey(scopedKey, actor);
        if (replayed.isPresent()) {
            log.info("批量整改提交幂等回放：key={} 复用 jobId={}", scopedKey, replayed.get().jobId());
            return replayed.get();
        }

        // ② 行校验（预览同款）：存在 ERROR 行 → 400 SAE-REM-1003
        ParsedFile parsed = loadAndParse(fileId, actor);
        boolean submitterIsAdmin = isAdmin(actor);
        int okRows = 0;
        int invalidRows = 0;
        for (BatchRow row : parsed.rows()) {
            String status = validateRow(row, userId, submitterIsAdmin).verdict().status();
            if (RemediationRowValidator.STATUS_ERROR.equals(status)) {
                invalidRows++;
            } else if (RemediationRowValidator.STATUS_OK.equals(status)) {
                okRows++;
            }
        }
        if (invalidRows > 0) {
            throw new ApiException(ErrorCode.REM_1003,
                    "存在无法处理的行，请先修正或改用 Excel 重新上传（错误 " + invalidRows + " 行），可先调用预览定位");
        }
        if (okRows == 0) {
            throw new ApiException(ErrorCode.REM_1001, "文件中没有可生成整改方案的有效行");
        }
        long estimatedCalls = (long) okRows * CALLS_PER_ROW;

        // ③ 预算预检：预计调用数超当日剩余额度 → 400 SAE-AI-4004
        int dailyLimit = budget.dailyCallLimit();
        long usedToday = budget.usedCallsToday();
        if (dailyLimit > 0 && usedToday + estimatedCalls > dailyLimit) {
            throw new ApiException(ErrorCode.AI_4004,
                    "预计 AI 调用 " + estimatedCalls + " 次超过今日剩余额度（上限 " + dailyLimit + "，已用 "
                            + usedToday + "），请明日再试或减少行数");
        }

        // ④ 并发上限：本人 RUNNING 的批量整改任务 ≥2 → 400 SAE-REM-1004
        long running = jobService.countByStateAndCreator(JobTypes.REMEDIATION_BATCH, "RUNNING", userId);
        if (running >= MAX_RUNNING_BATCHES) {
            throw new ApiException(ErrorCode.REM_1004,
                    "已有 " + running + " 个批量任务在处理，请稍后再试");
        }

        // ⑤ 提交任务（202）；幂等键作用域：<scope>:<userId>:<key>，复用 job 表幂等唯一索引
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("fileId", fileId);
        payload.put("validRowCount", okRows);
        payload.put("estimatedCalls", estimatedCalls);
        payload.put("submitterUserId", userId);
        payload.put("submitterUsername", actor.username());
        payload.put("submitterIsAdmin", submitterIsAdmin);
        com.sae.batch.api.JobDto job = jobService.submit(JobTypes.REMEDIATION_BATCH, payload, scopedKey, actor);

        // ⑥ 审计（提交者视角；target=JOB）
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("fileId", fileId);
        detail.put("validRowCount", okRows);
        detail.put("estimatedCalls", estimatedCalls);
        detail.put("jobId", job.jobId());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.REMEDIATION_BATCH_SUBMITTED,
                userId, actor.username(), "JOB", job.jobId(),
                "提交批量整改任务（有效行 " + okRows + "，预计 AI 调用 " + estimatedCalls + " 次）", detail));
        return job;
    }

    // ================================================================== 错误报告 / 结果导出

    /** GET /api/remediations/batch/{jobId}/error-report → xlsx（行号/列名/原因/原始内容）；无失败行 → 404 SAE-REM-2001。 */
    public ExportResult errorReport(String jobIdRaw) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long jobId = parseJobId(jobIdRaw);
        requireVisibleBatchJob(jobId, actor);
        List<ErrorReportRow> rows = new ArrayList<>();
        for (JobItemView item : jobItems.list(jobId)) {
            if (!"FAILED".equals(item.state())) {
                continue;
            }
            Map<String, Object> result = readResult(item);
            Map<String, Object> payload = asMap(result.get("payload"));
            rows.add(new ErrorReportRow(
                    item.rowNo() == null ? item.seqNo() : item.rowNo(),
                    str(result.get("errorColumn"), "-"),
                    item.errorMessage() == null ? "" : item.errorMessage(),
                    str(payload.get("rawContent"), "")));
        }
        if (rows.isEmpty()) {
            throw new ApiException(ErrorCode.REM_2001, "任务没有失败行，无需下载错误报告");
        }
        return new ExportResult(RemediationBatchXlsxWriter.errorReport(rows),
                "批量整改错误报告-" + jobId + ".xlsx");
    }

    /** GET /api/remediations/batch/{jobId}/result-export → xlsx（行号/问题单ID/状态/整改方案ID/版本/错误原因）；未结束 → 409 SAE-REM-2006。 */
    public ExportResult resultExport(String jobIdRaw) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long jobId = parseJobId(jobIdRaw);
        var job = requireVisibleBatchJob(jobId, actor);
        if (!TERMINAL_STATES.contains(job.state())) {
            throw new ApiException(ErrorCode.REM_2006, "任务尚未结束（当前状态 " + job.state() + "），暂不能导出结果");
        }
        List<ResultRow> rows = new ArrayList<>();
        for (JobItemView item : jobItems.list(jobId)) {
            Map<String, Object> result = readResult(item);
            Map<String, Object> payload = asMap(result.get("payload"));
            rows.add(new ResultRow(
                    item.rowNo() == null ? item.seqNo() : item.rowNo(),
                    item.refId() == null ? str(payload.get("issueId"), "") : item.refId(),
                    statusText(item.state()),
                    result.get("remediationId") == null ? "" : String.valueOf(result.get("remediationId")),
                    result.get("version") == null ? "" : String.valueOf(result.get("version")),
                    item.errorMessage() == null ? "" : item.errorMessage()));
        }
        return new ExportResult(RemediationBatchXlsxWriter.resultExport(rows),
                "批量整改结果-" + jobId + ".xlsx");
    }

    // ================================================================== 内部

    /** 校验任务可见性（复用 JobService 的 404 口径）且必须为批量整改任务；返回任务。 */
    private com.sae.batch.api.JobDto requireVisibleBatchJob(long jobId, CurrentUser actor) {
        com.sae.batch.api.JobDto job = jobService.get(jobId, actor); // 不存在/越权 → 404 SAE-JOB-2002
        if (!JobTypes.REMEDIATION_BATCH.equals(job.type())) {
            throw new ApiException(ErrorCode.REM_2001, "任务不存在或不是批量整改任务：" + jobId);
        }
        return job;
    }

    /** 读取并解析上传文件（预览与提交同款）：权限（本人或 ADMIN）+ 用途 + 解析。 */
    private ParsedFile loadAndParse(long fileId, CurrentUser actor) {
        // metadata 带 404 权限口径（非本人且非 ADMIN → 404 SAE-FILE-2001）；kind 为字符串枚举名
        com.sae.file.api.FileDto meta = fileService.metadata(fileId, actor);
        if (!com.sae.file.api.FileKind.REMEDIATION_BATCH.name().equals(meta.kind())) {
            throw new ApiException(ErrorCode.REM_1001, "文件用途不符（kind=" + meta.kind() + "），请上传 kind=REMEDIATION_BATCH 的批量整改文件");
        }
        byte[] bytes = fileService.readBytes(fileId);
        return BatchFileParser.parse(meta.extension(), bytes);
    }

    /** 单行校验结论：校验结论 + 问题单事实（预览回显状态用；为空表示问题单不存在或 ID 格式不合法）。 */
    private record RowValidation(Verdict verdict, IssueFacts facts) {
    }

    /**
     * 单行校验（校验器在 domain，预览与任务执行共用同一套规则）：
     * 先解析 ID（空/非数字时无需查问题单），再读事实与既有方案，最后统一交 {@link RemediationRowValidator} 判定。
     */
    private RowValidation validateRow(BatchRow row, long submitterUserId, boolean submitterIsAdmin) {
        Long parsedIssueId = parseIssueId(row.issueIdText());
        IssueFacts facts = parsedIssueId == null ? null : issuePort.issueFacts(parsedIssueId);
        boolean hasActive = facts != null && remediations.existsActiveByIssue(facts.issueId());
        RemediationRowValidator.RowIssue rowIssue = facts == null ? null
                : new RemediationRowValidator.RowIssue(facts.issueId(), facts.state(), facts.createdBy(), hasActive);
        return new RowValidation(
                RemediationRowValidator.validate(row.issueIdText(), rowIssue, submitterUserId, submitterIsAdmin),
                facts);
    }

    private static RowDto toRowDto(BatchRow row, Verdict verdict, String issueState) {
        List<RowErrorDto> errors = verdict.errors().stream()
                .map(e -> new RowErrorDto(e.column(), e.reason()))
                .toList();
        return new RowDto(row.rowNo(), row.issueIdText(), row.supplement(), row.ownerOverride(),
                row.deadlineOverride(), issueState, verdict.status(), errors);
    }

    private BudgetDto budgetOf(long estimatedCalls) {
        int dailyLimit = budget.dailyCallLimit();
        long usedToday = budget.usedCallsToday();
        boolean enough = dailyLimit <= 0 || usedToday + estimatedCalls <= dailyLimit;
        return new BudgetDto(dailyLimit, usedToday, enough);
    }

    private static String statusText(String state) {
        return switch (state == null ? "" : state) {
            case "PENDING" -> "待处理";
            case "RUNNING" -> "处理中";
            case "SUCCEEDED" -> "成功";
            case "FAILED" -> "失败";
            case "SKIPPED" -> "已跳过";
            default -> state == null ? "" : state;
        };
    }

    private Map<String, Object> readResult(JobItemView item) {
        if (item.resultJson() == null || item.resultJson().isBlank()) {
            return Map.of();
        }
        try {
            LinkedHashMap<String, Object> map = objectMapper.readValue(item.resultJson(), MAP_TYPE);
            return map == null ? Map.of() : map;
        } catch (RuntimeException ex) {
            log.warn("job_item.result JSON 解析失败 itemId={}：{}", item.id(), ex.getMessage());
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    private static String str(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value);
        return text.isBlank() ? fallback : text;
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

    private static long parseFileId(String raw) {
        Long id = parseLong(raw);
        if (id == null || id <= 0) {
            throw new ApiException(ErrorCode.REM_1001, "fileId 必须为数字字符串",
                    List.of(new FieldErrorItem("fileId", raw, "必须为数字")));
        }
        return id;
    }

    private static long parseJobId(String raw) {
        Long id = parseLong(raw);
        if (id == null || id <= 0) {
            throw new ApiException(ErrorCode.REM_2001, "任务不存在：" + raw);
        }
        return id;
    }

    private static Long parseLong(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty() || value.length() > 19) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static long parseUserId(CurrentUser actor) {
        if (actor == null || actor.userId() == null) {
            throw new IllegalStateException("缺少当前登录用户");
        }
        return Long.parseLong(actor.userId());
    }
}
