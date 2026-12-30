package com.sae.batch.app;

import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 进程内取消信号：{@code POST /api/jobs/{id}/cancel} 在置 DB 标记的同时置内存标记，
 * 让本实例正在执行该任务的 handler 在安全点尽快感知取消（不必等 DB 轮询）。
 *
 * <p>仅作加速：取消的权威来源仍是 job.cancel_requested_at；任务收尾（成功/失败/取消）后由 worker 清理。</p>
 */
@Component
public class JobSignals {

    private final ConcurrentHashMap<Long, Boolean> cancelFlags = new ConcurrentHashMap<>();

    public void requestCancel(long jobId) {
        cancelFlags.put(jobId, Boolean.TRUE);
    }

    public boolean isCancelRequested(long jobId) {
        return cancelFlags.containsKey(jobId);
    }

    public void clear(long jobId) {
        cancelFlags.remove(jobId);
    }
}
