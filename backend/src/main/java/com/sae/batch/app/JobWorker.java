package com.sae.batch.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.batch.api.JobHandler;
import com.sae.batch.api.JobPermanentException;
import com.sae.batch.infra.JobProperties;
import com.sae.batch.infra.JobRepository;
import com.sae.batch.infra.JobRepository.JobRow;
import com.sae.batch.infra.JobRepository.RecoveryResult;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 任务执行器：DB 任务表 + 有界线程池（ADR-0008）。
 *
 * <ul>
 *   <li>调度：单飞调度线程每 {@code pollIntervalMs} 轮询，最多同时持有 {@code poolMax} 个已领取任务
 *       （领取前检查 activeJobs，池满不领取，避免 CallerRuns 阻塞调度或队列无限堆积）；</li>
 *   <li>回收：启动时先回收一次（PENDING 待取消 → CANCELLED；RUNNING 租约过期 → 退 PENDING 或 FAILED），
 *       之后每 {@code recoveryIntervalMs} 定时回收；</li>
 *   <li>执行：handler 正常返回 → 若已请求取消则 CANCELLED，否则 SUCCEEDED；抛 {@link JobPermanentException}
 *       → 立即 FAILED；抛其它异常 → attempt &lt; maxAttempts 时退回 PENDING 重试，否则 FAILED（SAE-JOB-4001）；
 *       心跳/进度发现租约失效（{@link LeaseLostException}）→ 不写终态直接返回（由回收器/新 attempt 接管）；</li>
 *   <li>自动心跳：每个运行中任务每 {@code heartbeatSeconds} 续租一次，收尾时取消。</li>
 * </ul>
 */
@Component
public class JobWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);
    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final String DEFAULT_ERROR_CODE = "SAE-JOB-4001";

    private final JobRepository jobs;
    private final JobSignals signals;
    private final JobProperties properties;
    private final ObjectMapper objectMapper;
    private final AuditRecorder audit;
    private final Map<String, JobHandler> handlers;
    private final AtomicInteger activeJobs = new AtomicInteger();

    private volatile boolean running;
    private ThreadPoolTaskExecutor executor;
    private ScheduledExecutorService dispatcher;
    private ScheduledExecutorService heartbeats;
    private ScheduledFuture<?> pollFuture;
    private ScheduledFuture<?> recoveryFuture;

    public JobWorker(JobRepository jobs, JobSignals signals, JobProperties properties, ObjectMapper objectMapper,
                     AuditRecorder audit, ObjectProvider<JobHandler> handlerProvider) {
        this.jobs = jobs;
        this.signals = signals;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.audit = audit;
        Map<String, JobHandler> registered = new LinkedHashMap<>();
        handlerProvider.orderedStream().forEach(handler -> {
            String type = handler.jobType();
            if (type == null || type.isBlank()) {
                throw new IllegalStateException("JobHandler.jobType() 不能为空：" + handler.getClass().getName());
            }
            JobHandler previous = registered.putIfAbsent(type, handler);
            if (previous != null) {
                // 重复注册属于编码错误：启动即失败，避免随机分派到其中一个处理器
                throw new IllegalStateException("任务处理器重复注册：jobType=" + type
                        + "（" + previous.getClass().getName() + " 与 " + handler.getClass().getName() + "）");
            }
        });
        this.handlers = Map.copyOf(registered);
    }

    // ------------------------------------------------------------------ 生命周期

    @Override
    public void start() {
        if (running) {
            return;
        }
        running = true;
        try {
            RecoveryResult recovered = jobs.recoverStale();
            if (recovered.total() > 0) {
                log.info("启动回收任务：取消排队 {}，退回重试 {}，超限失败 {}",
                        recovered.cancelledPending(), recovered.requeued(), recovered.failed());
            }
        } catch (RuntimeException ex) {
            // 启动回收失败不阻塞应用启动：后续定时回收会重试
            log.warn("启动回收任务失败（等待定时回收重试）：{}", ex.getMessage());
        }

        int core = Math.max(1, properties.poolCore());
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(core);
        executor.setMaxPoolSize(Math.max(core, properties.poolMax()));
        executor.setQueueCapacity(Math.max(1, properties.queueCapacity()));
        executor.setThreadNamePrefix("sae-job-");
        executor.setDaemon(true);
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(0);
        executor.initialize();

        dispatcher = Executors.newSingleThreadScheduledExecutor(daemonThreadFactory("sae-job-dispatcher"));
        heartbeats = Executors.newSingleThreadScheduledExecutor(daemonThreadFactory("sae-job-heartbeat"));

        long pollInterval = Math.max(10L, properties.pollIntervalMs());
        long recoveryInterval = Math.max(1000L, properties.recoveryIntervalMs());
        pollFuture = dispatcher.scheduleWithFixedDelay(this::dispatchSafely, pollInterval, pollInterval,
                TimeUnit.MILLISECONDS);
        recoveryFuture = dispatcher.scheduleWithFixedDelay(this::recoverSafely, recoveryInterval, recoveryInterval,
                TimeUnit.MILLISECONDS);
        log.info("任务 worker 已启动：并发上限 {}，已注册处理器 {}，轮询 {}ms，租约 {}s，心跳 {}s",
                Math.max(1, properties.poolMax()), handlers.keySet(), pollInterval, properties.leaseSeconds(),
                properties.heartbeatSeconds());
    }

    @Override
    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        if (pollFuture != null) {
            pollFuture.cancel(false);
        }
        if (recoveryFuture != null) {
            recoveryFuture.cancel(false);
        }
        if (dispatcher != null) {
            dispatcher.shutdownNow();
        }
        if (heartbeats != null) {
            heartbeats.shutdownNow();
        }
        if (executor != null) {
            executor.shutdown();
        }
        log.info("任务 worker 已停止");
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /**
     * 立即执行一次回收（与启动回收、定时回收同一套 SQL）。测试可直接调用以获得确定性时序。
     */
    public RecoveryResult recoverNow() {
        RecoveryResult recovered = jobs.recoverStale();
        if (recovered.total() > 0) {
            log.info("回收任务：取消排队 {}，退回重试 {}，超限失败 {}",
                    recovered.cancelledPending(), recovered.requeued(), recovered.failed());
        }
        return recovered;
    }

    // ------------------------------------------------------------------ 调度与回收

    private void recoverSafely() {
        if (!running) {
            return;
        }
        try {
            recoverNow();
        } catch (RuntimeException ex) {
            log.warn("定时回收任务失败：{}", ex.getMessage());
        }
    }

    private void dispatchSafely() {
        if (!running) {
            return;
        }
        try {
            int limit = Math.max(1, properties.poolMax());
            while (running && activeJobs.get() < limit) {
                Optional<JobRow> claimed = jobs.claimNext(properties.leaseSeconds());
                if (claimed.isEmpty()) {
                    break;
                }
                JobRow job = claimed.get();
                activeJobs.incrementAndGet();
                try {
                    executor.execute(() -> run(job));
                } catch (RuntimeException ex) {
                    // 线程池拒绝（队列满/已关闭）：归还计数并退回 PENDING，等下一轮
                    activeJobs.decrementAndGet();
                    log.warn("任务提交线程池失败 jobId={}：{}", job.id(), ex.getMessage());
                    try {
                        jobs.requeue(job.id(), job.attempt(), DEFAULT_ERROR_CODE, "任务线程池暂时不可用，稍后重试");
                    } catch (RuntimeException requeueEx) {
                        log.warn("任务回退 PENDING 失败 jobId={}：{}", job.id(), requeueEx.getMessage());
                    }
                    break;
                }
            }
        } catch (RuntimeException ex) {
            // 数据库瞬断等：本轮放弃，下一轮重试（不抛出，保持调度线程存活）
            log.warn("任务领取轮询异常：{}", ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ 单个任务执行

    private void run(JobRow job) {
        ScheduledFuture<?> heartbeatFuture = null;
        try {
            Map<String, Object> payload;
            try {
                payload = parsePayload(job.payloadJson());
            } catch (RuntimeException ex) {
                jobs.finishFailed(job.id(), job.attempt(), DEFAULT_ERROR_CODE,
                        truncate("任务 payload 不是合法 JSON 对象：" + ex.getMessage(), 1000), null);
                return;
            }
            JobHandler handler = handlers.get(job.jobType());
            if (handler == null) {
                // 白名单内但当前没有注册处理器（如 M3 才接入的能力）：直接失败，不浪费重试
                jobs.finishFailed(job.id(), job.attempt(), DEFAULT_ERROR_CODE,
                        "未注册任务处理器：" + job.jobType(), null);
                return;
            }
            JobContextImpl ctx = new JobContextImpl(job, payload, objectMapper, jobs, signals,
                    properties.leaseSeconds());
            int heartbeatSeconds = Math.max(1, properties.heartbeatSeconds());
            heartbeatFuture = heartbeats.scheduleWithFixedDelay(ctx::heartbeatQuietly, heartbeatSeconds,
                    heartbeatSeconds, TimeUnit.SECONDS);
            try {
                handler.handle(ctx);
                if (ctx.cancelConfirmed()) {
                    // 约定：handler 检测到取消直接 return；worker 统一写 CANCELLED（保留已产出结果）
                    jobs.finishCancelled(job.id(), job.attempt(), ctx.resultJson());
                    recordCancelAudit(job);
                } else if (ctx.partialRequested()) {
                    // 行级任务部分成功（M6 批量整改）：写 PARTIAL，结果摘要保留 succeeded/failed/skipped 明细
                    jobs.finishPartial(job.id(), job.attempt(), ctx.resultJson());
                } else {
                    jobs.finishSuccess(job.id(), job.attempt(), ctx.resultJson());
                }
            } catch (LeaseLostException ex) {
                // 租约已被回收：不再写任何终态，由回收器 / 新 attempt 接管
                log.warn("任务租约已失效，放弃写终态 jobId={} attempt={}", job.id(), job.attempt());
            } catch (JobPermanentException ex) {
                String code = ex.errorCode() == null || ex.errorCode().isBlank() ? DEFAULT_ERROR_CODE : ex.errorCode();
                jobs.finishFailed(job.id(), job.attempt(), code, truncate(ex.getMessage(), 1000),
                        ctx.resultJsonOrNull());
            } catch (Exception ex) {
                String message = truncate(ex.getClass().getSimpleName() + ": " + safeMessage(ex), 1000);
                if (ctx.cancelConfirmed()) {
                    jobs.finishCancelled(job.id(), job.attempt(), ctx.resultJson());
                    recordCancelAudit(job);
                } else if (job.attempt() < job.maxAttempts()) {
                    jobs.requeue(job.id(), job.attempt(), DEFAULT_ERROR_CODE, message);
                    log.warn("任务执行异常，等待重试 jobId={} attempt={}/{}：{}", job.id(), job.attempt(),
                            job.maxAttempts(), message);
                } else {
                    jobs.finishFailed(job.id(), job.attempt(), DEFAULT_ERROR_CODE, message, ctx.resultJsonOrNull());
                    log.warn("任务重试耗尽，标记失败 jobId={} attempt={}：{}", job.id(), job.attempt(), message);
                }
            }
        } catch (RuntimeException ex) {
            // 收尾路径自身出错（如数据库瞬断）：任务保持 RUNNING，由租约回收兜底
            log.error("任务收尾异常 jobId={} attempt={}", job.id(), job.attempt(), ex);
        } finally {
            if (heartbeatFuture != null) {
                heartbeatFuture.cancel(false);
            }
            signals.clear(job.id());
            activeJobs.decrementAndGet();
        }
    }

    private Map<String, Object> parsePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return Map.of();
        }
        LinkedHashMap<String, Object> parsed = objectMapper.readValue(payloadJson, MAP_TYPE);
        return parsed == null ? Map.of() : parsed;
    }

    private void recordCancelAudit(JobRow job) {
        try {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("type", job.jobType());
            detail.put("attempt", job.attempt());
            audit.record(new AuditRecord(AuditCategory.SYSTEM, AuditActions.JOB_CANCELLED,
                    null, "system", "JOB", String.valueOf(job.id()),
                    "任务已按请求取消：" + job.jobType(), detail));
        } catch (RuntimeException ex) {
            // 审计失败不影响任务终态
            log.warn("写任务取消审计失败 jobId={}：{}", job.id(), ex.getMessage());
        }
    }

    private static String safeMessage(Throwable ex) {
        return ex.getMessage() == null ? "" : ex.getMessage();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private static ThreadFactory daemonThreadFactory(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }
}
