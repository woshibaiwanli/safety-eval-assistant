package com.sae.batch.app;

import com.sae.batch.api.JobContext;
import com.sae.batch.infra.JobRepository;
import com.sae.batch.infra.JobRepository.JobRow;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.ObjectMapper;

/**
 * 任务执行上下文实现：payload 读取、进度上报、手动心跳、取消感知与结果摘要收集。
 *
 * <p>所有 DB 调用都在 worker 线程直接执行（单条 SQL 自动提交，无长事务）。
 * 心跳/进度更新带 attempt fencing：更新不到行即视为租约失效，抛 {@link LeaseLostException} 让 handler 停止。
 * 取消感知 = 内存信号（快）|| 每 ≥1 秒查一次 DB 的 cancel_requested_at（跨实例亦生效）。</p>
 */
class JobContextImpl implements JobContext {

    private static final long CANCEL_DB_CHECK_INTERVAL_NANOS = 1_000_000_000L;

    private final long jobId;
    private final String jobType;
    private final int attempt;
    private final int leaseSeconds;
    private final Map<String, Object> payload;
    private final ObjectMapper objectMapper;
    private final JobRepository jobs;
    private final JobSignals signals;

    private final Map<String, Object> result = new LinkedHashMap<>();

    private int progressTotal;
    private int progressDone;
    private long lastCancelDbCheckNanos;
    private boolean cancelDbChecked;
    private boolean partialRequested;

    JobContextImpl(JobRow job, Map<String, Object> payload, ObjectMapper objectMapper, JobRepository jobs,
                   JobSignals signals, int leaseSeconds) {
        this.jobId = job.id();
        this.jobType = job.jobType();
        this.attempt = job.attempt();
        this.leaseSeconds = leaseSeconds;
        this.payload = payload == null ? Map.of() : payload;
        this.objectMapper = objectMapper;
        this.jobs = jobs;
        this.signals = signals;
        this.progressTotal = job.progressTotal();
        this.progressDone = job.progressDone();
    }

    @Override
    public long jobId() {
        return jobId;
    }

    @Override
    public String jobType() {
        return jobType;
    }

    @Override
    public Map<String, Object> payload() {
        return Collections.unmodifiableMap(payload);
    }

    @Override
    public String payloadString(String key) {
        Object value = payload.get(key);
        return value == null ? null : String.valueOf(value);
    }

    @Override
    public Long payloadLong(String key) {
        Object value = payload.get(key);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    @Override
    public boolean cancelRequested() {
        if (signals.isCancelRequested(jobId)) {
            return true;
        }
        long now = System.nanoTime();
        if (!cancelDbChecked || now - lastCancelDbCheckNanos >= CANCEL_DB_CHECK_INTERVAL_NANOS) {
            cancelDbChecked = true;
            lastCancelDbCheckNanos = now;
            return dbCancelRequested();
        }
        return false;
    }

    @Override
    public void heartbeat() {
        if (!jobs.heartbeat(jobId, attempt, leaseSeconds)) {
            throw new LeaseLostException("任务租约已失效");
        }
    }

    @Override
    public void progressTotal(int total) {
        int newTotal = Math.max(total, 0);
        if (progressDone > newTotal) {
            progressDone = newTotal;
        }
        progressTotal = newTotal;
        persistProgress();
    }

    @Override
    public void progressDone(int done) {
        int newDone = Math.max(done, 0);
        if (newDone > progressTotal) {
            // total 尚未设置或设置偏小时自动抬高，保证 progress_done <= progress_total 的 CHECK 约束
            progressTotal = newDone;
        }
        progressDone = newDone;
        persistProgress();
    }

    @Override
    public void advance(int delta) {
        progressDone(progressDone + delta);
    }

    @Override
    public void putResult(String key, Object value) {
        result.put(key, value);
    }

    @Override
    public void markPartial() {
        partialRequested = true;
    }

    /** worker 收尾判定用：handler 是否请求了 PARTIAL（部分成功）收尾。 */
    boolean partialRequested() {
        return partialRequested;
    }

    private void persistProgress() {
        if (!jobs.updateProgress(jobId, attempt, progressDone, progressTotal)) {
            throw new LeaseLostException("任务租约已失效");
        }
    }

    /** 自动心跳线程用：异常静默忽略（fencing 会在后续进度/收尾写入时兜底）。 */
    void heartbeatQuietly() {
        try {
            heartbeat();
        } catch (RuntimeException ignored) {
            // 心跳失败不改状态：租约回收器与 attempt fencing 负责最终一致性
        }
    }

    /** 收尾判定用（不节流）：内存信号或 DB 标记任一为真即视为已请求取消。 */
    boolean cancelConfirmed() {
        return signals.isCancelRequested(jobId) || dbCancelRequested();
    }

    private boolean dbCancelRequested() {
        try {
            Optional<JobRow> row = jobs.findById(jobId);
            return row.isPresent() && row.get().cancelRequestedAt() != null;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    int attempt() {
        return attempt;
    }

    /** 结果摘要 JSON（至少 "{}"，用于成功/取消收尾）。 */
    String resultJson() {
        return objectMapper.writeValueAsString(result);
    }

    /** 结果摘要 JSON；没有任何产出时返回 null（用于失败收尾，避免写入空对象误导）。 */
    String resultJsonOrNull() {
        return result.isEmpty() ? null : objectMapper.writeValueAsString(result);
    }
}
