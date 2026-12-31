package com.sae.issue.api;

import com.sae.issue.app.IssueAppService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 问题单接口（/api/issues，m5-spec §B1）：
 *
 * <ul>
 *   <li>POST /api/issues → 201 IssueDto（DRAFT）；POST /{id}/extract → 同步 AI 抽取；</li>
 *   <li>POST /{id}/supplement（1–12 项回答，可 saveAsDraft）；GET /api/issues（state 多值/projectId/mine/q/分页）；</li>
 *   <li>GET/PATCH /{id}（PATCH 必带 If-Match，冲突 409 SAE-ISSUE-2003 + currentVersion）；</li>
 *   <li>score/manual、submit-review、reject、evidence、timeline；</li>
 *   <li>confirm/void/copy 支持 Idempotency-Key（24h 重放，重放响应带 {@code Idempotent-Replay: true}）。</li>
 * </ul>
 *
 * <p>权限：登录即可；非 ADMIN 只能读/操作本人问题单（越权统一 404），由应用层校验；控制器不做业务判断。</p>
 */
@RestController
@RequestMapping("/api/issues")
public class IssueController {

    private final IssueAppService appService;

    public IssueController(IssueAppService appService) {
        this.appService = appService;
    }

    /** 新建问题单 → 201 IssueDto（state=DRAFT）。 */
    @PostMapping
    public ResponseEntity<IssueDto> create(@RequestBody CreateRequest request) {
        IssueDto dto = appService.create(request == null ? null : request.projectId(),
                request == null ? null : request.inputText());
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    /** 同步 AI 抽取（STUB 毫秒级；AI 失败不抛，返回当前问题单并留痕降级）。 */
    @PostMapping("/{id}/extract")
    public IssueDto extract(@PathVariable long id) {
        return appService.extract(id);
    }

    /** 追问回答（可只填部分）。 */
    @PostMapping("/{id}/supplement")
    public IssueDto supplement(@PathVariable long id, @RequestBody(required = false) SupplementRequest request) {
        List<IssueAppService.Answer> answers =
                request == null || request.answers() == null ? List.of() : request.answers();
        boolean saveAsDraft = request != null && Boolean.TRUE.equals(request.saveAsDraft());
        return appService.supplement(id, answers, saveAsDraft);
    }

    /** 列表：state 多值（逗号分隔）、projectId、mine、q、分页；非 ADMIN 强制 mine=true。 */
    @GetMapping
    public com.sae.common.api.PageResponse<IssueDto> list(@RequestParam(required = false) String state,
                                                          @RequestParam(required = false) Long projectId,
                                                          @RequestParam(required = false) Boolean mine,
                                                          @RequestParam(required = false) String q,
                                                          @RequestParam(required = false) Integer page,
                                                          @RequestParam(required = false) Integer pageSize) {
        return appService.list(state, projectId, mine, q, page, pageSize);
    }

    /** 详情（本人或 ADMIN，否则 404）。 */
    @GetMapping("/{id}")
    public IssueDto get(@PathVariable long id) {
        return appService.get(id);
    }

    /** 编辑（If-Match 必带）：槽值/规范文本/条款/规则/数量单位 → 重算规范文本与扣分。 */
    @PatchMapping("/{id}")
    public IssueDto patch(@PathVariable long id,
                          @RequestHeader(value = "If-Match", required = false) String ifMatch,
                          @RequestBody(required = false) PatchRequest request) {
        int expectedVersion = com.sae.common.api.IfMatch.require(ifMatch);
        PatchRequest body = request == null ? new PatchRequest(null, null, null, null, null, null) : request;
        return appService.patch(id, expectedVersion, body.slots(), body.normalizedText(), body.clauseId(),
                body.ruleId(), body.quantity(), body.unit());
    }

    /** 人工核定扣分（RANGE 区间选择 / 覆盖调分；reason 必填）。 */
    @PostMapping("/{id}/score/manual")
    public IssueDto scoreManual(@PathVariable long id, @RequestBody ScoreManualRequest request) {
        ScoreManualRequest body = request == null ? new ScoreManualRequest(null, null, null) : request;
        return appService.scoreManual(id, body.points(), body.selectedPoints(), body.reason());
    }

    /** 提交复核（关键事实/条款/扣分校验）→ PENDING_REVIEW。 */
    @PostMapping("/{id}/submit-review")
    public IssueDto submitReview(@PathVariable long id) {
        return appService.submitReview(id);
    }

    /** 确认入台账（可选 Idempotency-Key）→ IssueDto + ledgerId + pendingEvidence + replayed。 */
    @PostMapping("/{id}/confirm")
    public ResponseEntity<Object> confirm(@PathVariable long id,
                                          @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IssueAppService.ConfirmOutcome outcome = appService.confirm(id, idempotencyKey);
        return buildOutcome(outcome.status(), outcome.body(), outcome.replayed());
    }

    /** 驳回（仅 PENDING_REVIEW；理由必填）→ REJECTED。 */
    @PostMapping("/{id}/reject")
    public IssueDto reject(@PathVariable long id, @RequestBody ReasonRequest request) {
        return appService.reject(id, request == null ? null : request.reason());
    }

    /** 作废（仅 CONFIRMED；理由必填；可选幂等键）→ VOIDED + 台账同步。 */
    @PostMapping("/{id}/void")
    public ResponseEntity<Object> voidIssue(@PathVariable long id, @RequestBody ReasonRequest request,
                                            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IssueAppService.VoidOutcome outcome =
                appService.voidIssue(id, request == null ? null : request.reason(), idempotencyKey);
        return buildOutcome(outcome.status(), outcome.body(), outcome.replayed());
    }

    /** 复制为新草稿（CONFIRMED/REJECTED；可选幂等键）→ 201 新 IssueDto。 */
    @PostMapping("/{id}/copy")
    public ResponseEntity<Object> copy(@PathVariable long id,
                                       @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        IssueAppService.CopyOutcome outcome = appService.copy(id, idempotencyKey);
        return buildOutcome(outcome.status(), outcome.body(), outcome.replayed());
    }

    /** 后补证据（1–10 条，每条 ≤200 字）。 */
    @PostMapping("/{id}/evidence")
    public IssueDto evidence(@PathVariable long id, @RequestBody(required = false) EvidenceRequest request) {
        List<String> items = request == null || request.items() == null
                ? List.of()
                : request.items().stream().map(item -> item == null ? null : item.description()).toList();
        return appService.addEvidence(id, items);
    }

    /** 时间轴（audit_event 聚合，倒序 ≤50 条）。 */
    @GetMapping("/{id}/timeline")
    public List<TimelineItemDto> timeline(@PathVariable long id) {
        return appService.timeline(id);
    }

    /** 幂等命中重放时带 Idempotent-Replay 头（body 为首次响应的 JSON）。 */
    private static ResponseEntity<Object> buildOutcome(int status, Object body, boolean replayed) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        if (replayed) {
            builder.header("Idempotent-Replay", "true");
        }
        return builder.body(body);
    }

    // ------------------------------------------------------------------ 请求体

    /** POST /api/issues 请求体。 */
    public record CreateRequest(String projectId, String inputText) {
    }

    /** POST /{id}/supplement 请求体。 */
    public record SupplementRequest(List<IssueAppService.Answer> answers, Boolean saveAsDraft) {
    }

    /** PATCH /{id} 请求体：slots 键 = 槽位键，值为 {value, unit?}。 */
    public record PatchRequest(Map<String, IssueAppService.SlotPatchInput> slots, String normalizedText,
                               String clauseId, String ruleId, BigDecimal quantity, String unit) {
    }

    /** score/manual 请求体：RANGE 用 selectedPoints（须在区间内）；reason 必填 ≤500 字。 */
    public record ScoreManualRequest(BigDecimal points, BigDecimal selectedPoints, String reason) {
    }

    /** reject/void 请求体。 */
    public record ReasonRequest(String reason) {
    }

    /** evidence 请求体。 */
    public record EvidenceRequest(List<EvidenceItem> items) {
        public record EvidenceItem(String description) {
        }
    }
}
