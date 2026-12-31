package com.sae.batch.api;

import java.util.List;

/**
 * 任务行（job_item）服务端口（M6）：供行级任务处理器（remediation 批量整改）与行级重试使用。
 *
 * <p>实现：{@code batch.app.JobItemAppService}。job_item 状态机：PENDING → RUNNING → SUCCEEDED/FAILED/SKIPPED；
 * 行级重试把 FAILED/SKIPPED 行置回 PENDING 并把任务退回 PENDING 重新领取。</p>
 */
public interface JobItemService {

    /** 按 seq_no 升序列出任务全部行。 */
    List<JobItemView> list(long jobId);

    /** 读取单行；不存在返回 null（调用方负责任务可见性校验）。 */
    JobItemView get(long jobId, long itemId);

    /**
     * 确保某一行存在并返回该行（含当前状态）：按 (job_id, row_no) 查找，不存在则插入 PENDING 行
     * （seq_no 由调用方保证唯一，payloadJson 写入 result jsonb）。幂等：重复调用返回已有行。
     */
    JobItemView ensureRow(long jobId, int seqNo, Integer rowNo, String refType, String refId, String payloadJson);

    /** 行开始处理：state → RUNNING 且 attempt + 1。 */
    void markRunning(long itemId);

    /** 行收终态（SUCCEEDED/FAILED/SKIPPED）：写错误码/错误信息/结果 JSON。 */
    void finish(long itemId, String state, String errorCode, String errorMessage, String resultJson);

    /** 单行重试：FAILED/SKIPPED → PENDING（清空错误与完成时间）；不可重试返回 false。 */
    boolean resetRowToPending(long itemId);

    /** 批量重试：把任务下所有 fromState（FAILED 或 SKIPPED）行置回 PENDING，返回重置行数。 */
    int resetRowsToPending(long jobId, String fromState);
}
