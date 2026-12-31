package com.sae.batch.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.batch.api.JobDto;
import com.sae.batch.api.JobItemService;
import com.sae.batch.api.JobRetryResult;
import com.sae.batch.api.JobService;
import com.sae.batch.api.JobTypes;
import com.sae.batch.infra.JobProperties;
import com.sae.batch.infra.JobRepository;
import com.sae.batch.infra.JobRepository.JobRow;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 任务用例：提交（幂等 key）、查询、列表、协作式取消。
 *
 * <p>权限口径：ADMIN 可查看/取消所有任务；其他角色只能查看/取消自己提交的任务，越权与不存在统一 404 SAE-JOB-2002。
 * 取消：PENDING 且未被领取 → 立即 CANCELLED；已被领取/RUNNING → 置 cancel_requested_at + 内存信号，
 * worker 在安全点停下列为 CANCELLED；终态再取消 → 409 SAE-JOB-2003；已请求取消则幂等返回当前任务。</p>
 */
@Service
public class JobAppService implements JobService {

    private static final Logger log = LoggerFactory.getLogger(JobAppService.class);
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);
    private static final int IDEMPOTENCY_KEY_MAX = 80;

    private static final Set<String> ALLOWED_TYPES = Set.of(
            JobTypes.KB_PARSE, JobTypes.KB_REINDEX, JobTypes.KB_INDEX,
            JobTypes.EMBEDDING_BACKFILL, JobTypes.REMEDIATION_BATCH);
    private static final Set<String> TERMINAL_STATES = Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");

    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final JobRepository jobs;
    private final JobItemService jobItems;
    private final JobSignals signals;
    private final JobProperties properties;
    private final ObjectMapper objectMapper;
    private final AuditRecorder audit;

    public JobAppService(JobRepository jobs, JobItemService jobItems, JobSignals signals, JobProperties properties,
                         ObjectMapper objectMapper, AuditRecorder audit) {
        this.jobs = jobs;
        this.jobItems = jobItems;
        this.signals = signals;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.audit = audit;
    }

    @Override
    @Transactional
    public JobDto submit(String jobType, Map<String, Object> payload, String idempotencyKey, CurrentUser actor) {
        if (jobType == null || !ALLOWED_TYPES.contains(jobType)) {
            throw new ApiException(ErrorCode.SYS_1001, "未知任务类型：" + jobType,
                    List.of(new FieldErrorItem("jobType", jobType, "不在任务类型白名单内")));
        }
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        if (key != null && key.length() > IDEMPOTENCY_KEY_MAX) {
            throw new ApiException(ErrorCode.SYS_1001, "Idempotency-Key 过长（最多 " + IDEMPOTENCY_KEY_MAX + " 个字符）",
                    List.of(new FieldErrorItem("Idempotency-Key", null, "最多 " + IDEMPOTENCY_KEY_MAX + " 个字符")));
        }
        if (key != null) {
            Optional<JobRow> existing = jobs.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                return toDto(existing.get());
            }
        }
        String payloadJson = serializePayload(payload);
        int maxAttempts = Math.min(3, Math.max(1, properties.maxAttempts()));
        long createdBy = parseUserId(actor);
        Optional<JobRow> inserted = jobs.insert(jobType, payloadJson, key, maxAttempts, createdBy, actor.username());
        if (inserted.isPresent()) {
            JobRow row = inserted.get();
            log.info("任务已提交 jobId={} type={} maxAttempts={} createdBy={}", row.id(), row.jobType(),
                    row.maxAttempts(), row.createdBy());
            return toDto(row);
        }
        // 命中 ON CONFLICT DO NOTHING：并发同 key 已被另一请求插入 → 返回已有任务（幂等）
        if (key != null) {
            JobRow existing = jobs.findByIdempotencyKey(key)
                    .orElseThrow(() -> new IllegalStateException("幂等键冲突但未找到已有任务：" + key));
            return toDto(existing);
        }
        throw new IllegalStateException("任务插入未返回结果");
    }

    @Override
    @Transactional(readOnly = true)
    public JobDto get(long jobId, CurrentUser actor) {
        return toDto(requireVisible(jobId, actor));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<JobDto> list(String state, String type, Integer page, Integer pageSize, CurrentUser actor) {
        PageQuery query = PageQuery.of(page, pageSize);
        String stateFilter = state == null || state.isBlank() ? null : state.trim();
        String typeFilter = type == null || type.isBlank() ? null : type.trim();
        // 非 ADMIN 强制只看自己提交的任务
        Long createdBy = isAdmin(actor) ? null : parseUserId(actor);
        long total = jobs.count(stateFilter, typeFilter, createdBy);
        List<JobDto> items = total == 0
                ? List.of()
                : jobs.search(stateFilter, typeFilter, createdBy, query.pageSize(), query.offset()).stream()
                        .map(this::toDto).toList();
        return PageResponse.of(items, query, total);
    }

    @Override
    @Transactional
    public JobDto cancel(long jobId, String reason, CurrentUser actor) {
        JobRow row = requireVisible(jobId, actor);
        if (TERMINAL_STATES.contains(row.state())) {
            throw new ApiException(ErrorCode.JOB_2003, "任务已处于终态（" + row.state() + "），不能再取消");
        }
        if (row.cancelRequestedAt() != null) {
            // 已请求取消：幂等返回当前任务（仍可能处于 RUNNING，等待 worker 在安全点停下）
            signals.requestCancel(jobId);
            return toDto(row);
        }
        if ("PENDING".equals(row.state())) {
            Optional<JobRow> cancelled = jobs.cancelPendingNow(jobId);
            if (cancelled.isPresent()) {
                JobRow result = cancelled.get();
                signals.clear(jobId);
                String cleanReason = reason == null ? "" : reason.trim();
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("type", result.jobType());
                if (!cleanReason.isEmpty()) {
                    detail.put("reason", cleanReason);
                }
                audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.JOB_CANCELLED,
                        parseUserId(actor), actor.username(), "JOB", String.valueOf(jobId),
                        "取消排队中的任务：" + result.jobType() + (cleanReason.isEmpty() ? "" : "（原因：" + cleanReason + "）"),
                        detail));
                return toDto(result);
            }
            // 刚被 worker 领取：落入下面的 RUNNING 分支
        }
        // RUNNING（或刚被领取）：置 DB 取消标记 + 内存信号，由 worker 在安全点协作式停下
        jobs.markCancelRequested(jobId);
        signals.requestCancel(jobId);
        JobRow latest = jobs.findById(jobId).orElseThrow(() -> notFound(jobId));
        if (TERMINAL_STATES.contains(latest.state())) {
            signals.clear(jobId);
            throw new ApiException(ErrorCode.JOB_2003, "任务已处于终态（" + latest.state() + "），不能再取消");
        }
        log.info("已请求取消任务 jobId={} state={} by={}", jobId, latest.state(), actor.username());
        return toDto(latest);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<JobDto> findByIdempotencyKey(String idempotencyKey, CurrentUser actor) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return jobs.findByIdempotencyKey(idempotencyKey.trim())
                .filter(row -> isAdmin(actor) || row.createdBy() == parseUserId(actor))
                .map(this::toDto);
    }

    @Override
    @Transactional(readOnly = true)
    public long countByStateAndCreator(String jobType, String state, long creatorId) {
        return jobs.count(state, jobType, creatorId);
    }

    @Override
    @Transactional
    public JobRetryResult retryItem(long jobId, long itemId, CurrentUser actor) {
        JobRow job = requireVisible(jobId, actor);
        requireRetryableJob(job);
        com.sae.batch.api.JobItemView item = jobItems.get(jobId, itemId);
        if (item == null) {
            throw notFound(jobId);
        }
        if (!"FAILED".equals(item.state()) && !"SKIPPED".equals(item.state())) {
            throw new ApiException(ErrorCode.JOB_2003,
                    "仅失败或已跳过的行可以重试（当前行状态：" + item.state() + "）");
        }
        jobItems.resetRowToPending(itemId);
        resetJobForRetry(job);
        log.info("行级重试：jobId={} itemId={} 已重置为 PENDING by={}", jobId, itemId, actor.username());
        return new JobRetryResult(String.valueOf(jobId), String.valueOf(itemId), 1);
    }

    @Override
    @Transactional
    public JobRetryResult retryFailedRows(long jobId, boolean onlyFailed, CurrentUser actor) {
        if (!onlyFailed) {
            throw new ApiException(ErrorCode.SYS_1001, "批量重试仅支持 onlyFailed=true",
                    List.of(new FieldErrorItem("onlyFailed", onlyFailed, "仅支持 true（只重置失败行）")));
        }
        JobRow job = requireVisible(jobId, actor);
        requireRetryableJob(job);
        int reset = jobItems.resetRowsToPending(jobId, "FAILED");
        if (reset == 0) {
            throw new ApiException(ErrorCode.JOB_2003, "任务没有可重试的失败行");
        }
        resetJobForRetry(job);
        log.info("批量行级重试：jobId={} 重置失败行 {} 个 by={}", jobId, reset, actor.username());
        return new JobRetryResult(String.valueOf(jobId), null, reset);
    }

    /** 行级重试前置校验：任务须为 FAILED/PARTIAL 终态，且 attempt < maxAttempts（超限 400 SAE-JOB-2004）。 */
    private void requireRetryableJob(JobRow job) {
        if (!"FAILED".equals(job.state()) && !"PARTIAL".equals(job.state())) {
            throw new ApiException(ErrorCode.JOB_2003,
                    "任务当前状态不允许行级重试（当前状态：" + job.state() + "，仅失败/部分成功任务可重试）");
        }
        if (job.attempt() >= job.maxAttempts()) {
            throw new ApiException(ErrorCode.JOB_2004,
                    "任务重试次数已达上限（" + job.maxAttempts() + " 次），无法再次重试");
        }
    }

    /** 任务退回 PENDING（worker 重新领取时 attempt 自动 +1 并回到 RUNNING）。 */
    private void resetJobForRetry(JobRow job) {
        if (!jobs.resetForRetry(job.id())) {
            // 并发窗口内状态被其他请求改变：重新读取并以当前状态报冲突
            JobRow latest = jobs.findById(job.id()).orElseThrow(() -> notFound(job.id()));
            throw new ApiException(ErrorCode.JOB_2003, "任务当前状态不允许行级重试（当前状态：" + latest.state() + "）");
        }
    }

    private JobRow requireVisible(long jobId, CurrentUser actor) {
        JobRow row = jobs.findById(jobId).orElseThrow(() -> notFound(jobId));
        if (!isAdmin(actor) && row.createdBy() != parseUserId(actor)) {
            throw notFound(jobId);
        }
        return row;
    }

    private String serializePayload(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            return "{}";
        }
        return objectMapper.writeValueAsString(payload);
    }

    private JobDto toDto(JobRow row) {
        return new JobDto(
                String.valueOf(row.id()),
                row.jobType(),
                row.state(),
                row.progressDone(),
                row.progressTotal(),
                row.attempt(),
                row.maxAttempts(),
                row.errorCode(),
                row.errorMessage(),
                row.cancelRequestedAt() != null,
                parseResult(row.resultJson()),
                displayTime(row.createdAt()),
                displayTime(row.startedAt()),
                displayTime(row.finishedAt()));
    }

    private Map<String, Object> parseResult(String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(resultJson, MAP_TYPE);
        } catch (RuntimeException ex) {
            log.warn("任务结果 JSON 解析失败：{}", ex.getMessage());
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

    private static ApiException notFound(long jobId) {
        return new ApiException(ErrorCode.JOB_2002, "任务不存在或无权访问：" + jobId);
    }

    private static OffsetDateTime displayTime(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
