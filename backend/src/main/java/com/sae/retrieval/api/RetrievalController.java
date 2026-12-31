package com.sae.retrieval.api;

import com.sae.batch.api.JobDto;
import com.sae.common.api.PageResponse;
import com.sae.retrieval.api.dto.FeedbackCreatedDto;
import com.sae.retrieval.api.dto.FeedbackDto;
import com.sae.retrieval.api.dto.FeedbackRequest;
import com.sae.retrieval.api.dto.IndexRequest;
import com.sae.retrieval.api.dto.IndexStatusDto;
import com.sae.retrieval.api.dto.SearchResponse;
import com.sae.retrieval.app.FeedbackAppService;
import com.sae.retrieval.app.RetrievalAppService;
import com.sae.retrieval.app.RetrievalIndexService;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 检索与 F1 匹配接口（契约 §3.5）：
 *
 * <ul>
 *   <li>POST /search（登录）→ 200 SearchResponse；</li>
 *   <li>POST /test（ADMIN）→ 200 SearchResponse（含 rawScores）；</li>
 *   <li>GET /status（ADMIN）→ 200 IndexStatusDto；</li>
 *   <li>POST /index（ADMIN，Header Idempotency-Key 可选）→ 202 JobDto；</li>
 *   <li>POST /feedback（登录）→ 201 {feedbackId, state}；</li>
 *   <li>GET /feedback（登录）→ 200 PageResponse&lt;FeedbackDto&gt;。</li>
 * </ul>
 *
 * <p>权限：ADMIN 端点用 @PreAuthorize（非 ADMIN → 403 SAE-AUTH-3003）；其余登录即可（未登录 401 SAE-AUTH-3001）。
 * 入参校验在应用层完成（错误码 SAE-RET-1001 + fieldErrors），控制器不做业务判断。</p>
 */
@RestController
@RequestMapping("/api/retrieval")
public class RetrievalController {

    private final RetrievalAppService retrievalAppService;
    private final RetrievalIndexService retrievalIndexService;
    private final FeedbackAppService feedbackAppService;

    public RetrievalController(RetrievalAppService retrievalAppService, RetrievalIndexService retrievalIndexService,
                               FeedbackAppService feedbackAppService) {
        this.retrievalAppService = retrievalAppService;
        this.retrievalIndexService = retrievalIndexService;
        this.feedbackAppService = feedbackAppService;
    }

    /** 检索（登录即可）；rawScores 恒为 null。 */
    @PostMapping("/search")
    public SearchResponse search(@RequestBody(required = false) Map<String, Object> body) {
        return retrievalAppService.search(body);
    }

    /** 检索测试台（仅 ADMIN）：与 /search 同一校验与响应，额外返回 rawScores（前 candidateLimit 条候选的原始分数）。 */
    @PostMapping("/test")
    @PreAuthorize("hasRole('ADMIN')")
    public SearchResponse testSearch(@RequestBody(required = false) Map<String, Object> body) {
        return retrievalAppService.testSearch(body);
    }

    /** 检索与索引状态（仅 ADMIN）。 */
    @GetMapping("/status")
    @PreAuthorize("hasRole('ADMIN')")
    public IndexStatusDto status() {
        return retrievalIndexService.status();
    }

    /** 提交 KB_INDEX 任务（仅 ADMIN；Header Idempotency-Key 可选）：body {versionId?} / {all?} / {} → 202 JobDto。 */
    @PostMapping("/index")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<JobDto> index(@RequestBody(required = false) IndexRequest request,
                                        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(retrievalIndexService.requestIndex(request, idempotencyKey));
    }

    /** 提交候选反馈（登录即可）→ 201 {feedbackId, state:"PENDING"}。 */
    @PostMapping("/feedback")
    public ResponseEntity<FeedbackCreatedDto> createFeedback(@RequestBody(required = false) FeedbackRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(feedbackAppService.create(request));
    }

    /** 查询反馈（登录即可）：非 ADMIN 只看自己；ADMIN 默认全部（mine=true 只看自己）；state 可空。 */
    @GetMapping("/feedback")
    public PageResponse<FeedbackDto> listFeedback(@RequestParam(required = false) Boolean mine,
                                                  @RequestParam(required = false) String state,
                                                  @RequestParam(required = false) Integer page,
                                                  @RequestParam(required = false) Integer pageSize) {
        return feedbackAppService.list(mine, state, page, pageSize);
    }
}
