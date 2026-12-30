package com.sae.batch.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 任务（batch）模块配置（application.yml 的 {@code sae.job.*}）。
 *
 * @param defaultRowsPerBatch 批量任务默认每批行数（供 M5/M6 批量整改复用）
 * @param maxRowsPerBatch     批量任务每批行数上限
 * @param poolCore            执行线程池核心线程数
 * @param poolMax             执行线程池最大线程数，同时是单实例并发执行任务数上限
 * @param queueCapacity       执行线程池队列容量
 * @param leaseSeconds        任务租约秒数（领取时租约 = now + leaseSeconds；心跳续租）
 * @param heartbeatSeconds    自动心跳间隔秒数
 * @param maxAttempts         默认最大尝试次数（提交时取 min(3, maxAttempts)）
 * @param pollIntervalMs      调度线程领取 PENDING 任务的轮询间隔（毫秒）
 * @param recoveryIntervalMs  定时回收过期租约/待取消任务的间隔（毫秒）
 */
@ConfigurationProperties(prefix = "sae.job")
public record JobProperties(
        int defaultRowsPerBatch,
        int maxRowsPerBatch,
        int poolCore,
        int poolMax,
        int queueCapacity,
        int leaseSeconds,
        int heartbeatSeconds,
        int maxAttempts,
        long pollIntervalMs,
        long recoveryIntervalMs) {
}
