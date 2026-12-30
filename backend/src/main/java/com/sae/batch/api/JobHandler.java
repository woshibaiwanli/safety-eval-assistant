package com.sae.batch.api;

import java.util.Map;

/**
 * 任务处理器 SPI：业务模块实现并注册为 Spring Bean；batch 模块只按 {@link #jobType()} 分派，不认识任何业务模块。
 *
 * <p>约束：{@link #handle(JobContext)} 在 worker 线程执行，不在 Spring 事务里；处理器内部自己控制事务（逐批短事务），
 * 并周期性调用 {@link JobContext#heartbeat()} 或检查 {@link JobContext#cancelRequested()}。</p>
 */
public interface JobHandler {

    /** 返回本处理器负责的 job_type（见 {@link JobTypes}）。 */
    String jobType();

    /**
     * 执行任务。正常返回 → SUCCEEDED；抛 {@link JobPermanentException} → 直接 FAILED 不重试；
     * 抛其它异常 → 按 max_attempts 重试，耗尽后 FAILED（SAE-JOB-4001）。
     */
    void handle(JobContext ctx) throws Exception;
}
