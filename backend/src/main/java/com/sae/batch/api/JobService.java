package com.sae.batch.api;

import com.sae.auth.api.CurrentUser;
import com.sae.common.api.PageResponse;
import java.util.Map;
import java.util.Optional;

/**
 * 任务服务端口（batch 模块对业务模块与 API 层暴露的入口）。
 *
 * <p>权限口径：ADMIN 可查看/取消所有任务；其他角色只能查看/取消自己提交的任务，越权与不存在统一 404 SAE-JOB-2002。</p>
 */
public interface JobService {

    /**
     * 提交任务：落 job（PENDING）后由 worker 异步领取。idempotencyKey 非空且已存在同 key 任务时返回已有任务（不新建）。
     * jobType 必须在白名单内；当前没有注册对应 JobHandler 时仍可提交，执行时会以 SAE-JOB-4001 失败。
     */
    JobDto submit(String jobType, Map<String, Object> payload, String idempotencyKey, CurrentUser actor);

    JobDto get(long jobId, CurrentUser actor);

    PageResponse<JobDto> list(String state, String type, Integer page, Integer pageSize, CurrentUser actor);

    /** 协作式取消：PENDING → 立即 CANCELLED；RUNNING → 置取消标记，worker 在安全点停下置 CANCELLED；终态 → 409 SAE-JOB-2003。 */
    JobDto cancel(long jobId, String reason, CurrentUser actor);

    /**
     * 按幂等键查可见任务（本人或 ADMIN，否则 empty）。M6 批量整改提交的幂等回放用：命中时直接返回已有任务，
     * 不再做行校验/预算/并发检查。
     */
    Optional<JobDto> findByIdempotencyKey(String idempotencyKey, CurrentUser actor);

    /** 统计某类型某状态下「该提交者」的任务数（始终按提交者过滤，M6 批量整改并发上限用）。 */
    long countByStateAndCreator(String jobType, String state, long creatorId);

    /**
     * 行级重试（M6）：把指定的 FAILED/SKIPPED 行置回 PENDING，并把任务退回 PENDING 等待 worker 重新领取
     * （领取时 attempt +1）。约束：任务须为 FAILED/PARTIAL 终态且 attempt &lt; maxAttempts（超限 400 SAE-JOB-2004）；
     * 行不属于该任务 404 SAE-JOB-2002，行状态不可重试 409 SAE-JOB-2003。
     */
    JobRetryResult retryItem(long jobId, long itemId, CurrentUser actor);

    /**
     * 批量行级重试（M6）：把任务下所有 FAILED 行置回 PENDING 并把任务退回 PENDING（约束同上）；
     * 仅支持 onlyFailed=true；无可重试行 → 409 SAE-JOB-2003。
     */
    JobRetryResult retryFailedRows(long jobId, boolean onlyFailed, CurrentUser actor);
}
