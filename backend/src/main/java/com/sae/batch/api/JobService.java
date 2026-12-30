package com.sae.batch.api;

import com.sae.auth.api.CurrentUser;
import com.sae.common.api.PageResponse;
import java.util.Map;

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
}
