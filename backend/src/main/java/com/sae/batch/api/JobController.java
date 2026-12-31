package com.sae.batch.api;

import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.PageResponse;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 任务查询、取消与行级重试接口（登录即可访问；ADMIN 可看/取消/重试全部，其他角色仅限本人提交的任务，
 * 越权与不存在统一 404 SAE-JOB-2002）。
 */
@RestController
@RequestMapping("/api/jobs")
public class JobController {

    private final JobService jobService;
    private final CurrentUserProvider currentUserProvider;

    public JobController(JobService jobService, CurrentUserProvider currentUserProvider) {
        this.jobService = jobService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public PageResponse<JobDto> list(@RequestParam(required = false) String state,
                                     @RequestParam(required = false) String type,
                                     @RequestParam(required = false) Integer page,
                                     @RequestParam(required = false) Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return jobService.list(state, type, page, pageSize, actor);
    }

    @GetMapping("/{jobId}")
    public JobDto get(@PathVariable long jobId) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return jobService.get(jobId, actor);
    }

    /** 取消任务：请求体可空（可带 {@code {"reason":"..."}}）；返回取消后的任务态。 */
    @PostMapping("/{jobId}/cancel")
    public JobDto cancel(@PathVariable long jobId, @RequestBody(required = false) Map<String, Object> body) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        String reason = null;
        if (body != null && body.get("reason") != null) {
            reason = String.valueOf(body.get("reason"));
        }
        return jobService.cancel(jobId, reason, actor);
    }

    /**
     * 行级重试（M6）：把指定的 FAILED/SKIPPED 行置回 PENDING 并把任务退回 PENDING 重新领取 → 202。
     * 约束与错误码见 {@link JobService#retryItem}。
     */
    @PostMapping("/{jobId}/items/{itemId}/retry")
    public ResponseEntity<JobRetryResult> retryItem(@PathVariable long jobId, @PathVariable long itemId) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return ResponseEntity.accepted().body(jobService.retryItem(jobId, itemId, actor));
    }

    /** 批量行级重试（M6）：重置任务下全部失败行（body {@code {"onlyFailed":true}}）→ 202。 */
    @PostMapping("/{jobId}/items/retry")
    public ResponseEntity<JobRetryResult> retryFailedRows(@PathVariable long jobId,
                                                          @RequestBody(required = false) Map<String, Object> body) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        boolean onlyFailed = body != null && Boolean.TRUE.equals(body.get("onlyFailed"));
        return ResponseEntity.accepted().body(jobService.retryFailedRows(jobId, onlyFailed, actor));
    }
}
