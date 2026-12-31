package com.sae.batch.api;

import java.util.Map;

/** 任务执行上下文：payload 读取、进度上报、心跳、取消感知与结果摘要写入。 */
public interface JobContext {

    long jobId();

    String jobType();

    /** 提交时传入的 payload（只读）。 */
    Map<String, Object> payload();

    /** 取字符串参数；缺失返回 null。 */
    String payloadString(String key);

    /** 取 long 参数；缺失返回 null。 */
    Long payloadLong(String key);

    /** 是否已请求取消（内存标记 + DB 标记；处理器应在安全点检查并尽快返回）。 */
    boolean cancelRequested();

    /** 续租心跳：把 lease_until 推到 now + lease-seconds（带 attempt fencing）。 */
    void heartbeat();

    /** 设置进度总数（写 job.progress_total）。 */
    void progressTotal(int total);

    /** 设置已完成数（写 job.progress_done，必须 <= progress_total）。 */
    void progressDone(int done);

    /** 已完成数 +delta。 */
    void advance(int delta);

    /** 写入结果摘要的某个字段（任务成功/失败后落 job.result jsonb）。 */
    void putResult(String key, Object value);

    /**
     * 标记「部分成功」收尾（M6 行级任务）：handler 正常返回后由 worker 写 PARTIAL（而非 SUCCEEDED）。
     * 已请求取消时取消优先（CANCELLED）；全部失败时建议抛 {@link JobPermanentException} 走 FAILED。
     */
    void markPartial();
}
