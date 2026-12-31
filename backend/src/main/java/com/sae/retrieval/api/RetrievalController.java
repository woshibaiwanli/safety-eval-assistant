package com.sae.retrieval.api;

import com.sae.batch.api.JobDto;
import com.sae.retrieval.api.dto.IndexRequest;
import com.sae.retrieval.api.dto.IndexStatusDto;
import com.sae.retrieval.api.dto.SearchResponse;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * 检索与 F1 匹配接口（契约 §3.5）：
 *
 * <ul>
 *   <li>POST /search（登录）→ 200 SearchResponse；</li>
 *   <li>GET /status（ADMIN）→ 200 IndexStatusDto；</li>
 *   <li>POST /index（ADMIN，Header Idempotency-Key 可选）→ 202 JobDto。</li>
 * </ul>
 *
 * <p>权限：ADMIN 端点用 @PreAuthorize（非 ADMIN → 403 SAE-AUTH-3003）；其余登录即可（未登录 401 SAE-AUTH-3001）。
 * 入参校验在应用层完成（错误码 SAE-RET-1001 + fieldErrors），控制器不做业务判断。</p>
 *
 * <p>M9：原检索测试台（POST /test，返回 rawScores）与候选反馈（POST/GET /feedback）随前端检索测试页与标准匹配页下线，
 * 索引状态与重建由知识库页「索引管理」弹窗调用 /status、/index；检索由智能助手（Agent 的 kb_search 工具）承接；
 * retrieval_feedback 表与历史数据保留。</p>
 */
@RestController
@RequestMapping("/api/retrieval")
public class RetrievalController {

    private final RetrievalAppService retrievalAppService;
    private final RetrievalIndexService retrievalIndexService;

    public RetrievalController(RetrievalAppService retrievalAppService, RetrievalIndexService retrievalIndexService) {
        this.retrievalAppService = retrievalAppService;
        this.retrievalIndexService = retrievalIndexService;
    }

    /** 检索（登录即可）。 */
    @PostMapping("/search")
    public SearchResponse search(@RequestBody(required = false) Map<String, Object> body) {
        return retrievalAppService.search(body);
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
}
