package com.sae.retrieval.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.retrieval.api.dto.FeedbackCreatedDto;
import com.sae.retrieval.api.dto.FeedbackDto;
import com.sae.retrieval.api.dto.FeedbackRequest;
import com.sae.retrieval.infra.RetrievalFeedbackRepository;
import com.sae.retrieval.infra.RetrievalFeedbackRepository.FeedbackRow;
import com.sae.retrieval.infra.RetrievalLogRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 检索候选反馈（契约 §3.4）：只写入 PENDING 与查询，不改当次检索结果、不改条款表。
 *
 * <ul>
 *   <li>create：reason 枚举（大小写不敏感，非法/缺失 → 400 SAE-RET-1001 fieldErrors.reason）；note ≤500（超 → 1001）；
 *       clauseId 必须为存在的条款（数字且 kbPort.clauseExists，否则 404 SAE-RET-2001）；retrievalLogId 可空，非空须为存在的
 *       retrieval_log id（否则 404 SAE-RET-2001）；写审计 RETRIEVAL_FEEDBACK_CREATED；返回 {feedbackId, state:"PENDING"}；</li>
 *   <li>list：非 ADMIN 强制只看自己；ADMIN 默认看全部（mine=true 时只看自己）；state 可空，非法 → 400 SAE-RET-1001
 *       fieldErrors.state；分页 PageResponse。</li>
 * </ul>
 */
@Service
public class FeedbackAppService {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);
    private static final Set<String> REASONS = Set.of(
            "NOT_RELEVANT", "CROSS_INDUSTRY", "WRONG_CLAUSE_NO", "QUOTE_MISMATCH");
    private static final Set<String> STATES = Set.of("PENDING", "ACCEPTED", "REJECTED");
    private static final int NOTE_MAX = 500;

    private final KbRetrievalPort kbPort;
    private final RetrievalFeedbackRepository feedbackRepository;
    private final RetrievalLogRepository retrievalLogRepository;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder audit;

    public FeedbackAppService(KbRetrievalPort kbPort, RetrievalFeedbackRepository feedbackRepository,
                              RetrievalLogRepository retrievalLogRepository, CurrentUserProvider currentUserProvider,
                              AuditRecorder audit) {
        this.kbPort = kbPort;
        this.feedbackRepository = feedbackRepository;
        this.retrievalLogRepository = retrievalLogRepository;
        this.currentUserProvider = currentUserProvider;
        this.audit = audit;
    }

    /** POST /api/retrieval/feedback：新建 PENDING 反馈并写审计。 */
    @Transactional
    public FeedbackCreatedDto create(FeedbackRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());
        FeedbackRequest req = request == null ? new FeedbackRequest(null, null, null, null) : request;

        List<FieldErrorItem> errors = new ArrayList<>();
        String reason = req.reason() == null ? null : req.reason().trim().toUpperCase(Locale.ROOT);
        if (reason == null || reason.isEmpty()) {
            errors.add(new FieldErrorItem("reason", req.reason(),
                    "reason 不能为空，取值：NOT_RELEVANT / CROSS_INDUSTRY / WRONG_CLAUSE_NO / QUOTE_MISMATCH"));
        } else if (!REASONS.contains(reason)) {
            errors.add(new FieldErrorItem("reason", req.reason(),
                    "reason 非法，取值：NOT_RELEVANT / CROSS_INDUSTRY / WRONG_CLAUSE_NO / QUOTE_MISMATCH"));
        }
        String note = req.note() == null ? "" : req.note().trim();
        if (note.length() > NOTE_MAX) {
            errors.add(new FieldErrorItem("note", req.note(), "note 长度不能超过 " + NOTE_MAX + " 个字符"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.RET_1001, "反馈入参校验失败", errors);
        }

        Long clauseId = parseLongStrict(req.clauseId());
        if (clauseId == null || clauseId <= 0 || !kbPort.clauseExists(clauseId)) {
            throw new ApiException(ErrorCode.RET_2001, "条款不存在：" + req.clauseId());
        }
        Long retrievalLogId = null;
        if (req.retrievalLogId() != null && !req.retrievalLogId().isBlank()) {
            Long parsed = parseLongStrict(req.retrievalLogId());
            if (parsed == null || parsed <= 0 || !retrievalLogRepository.exists(parsed)) {
                throw new ApiException(ErrorCode.RET_2001, "检索记录不存在：" + req.retrievalLogId());
            }
            retrievalLogId = parsed;
        }

        long feedbackId = feedbackRepository.insert(retrievalLogId, clauseId, reason, note, userId);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("feedbackId", String.valueOf(feedbackId));
        detail.put("clauseId", String.valueOf(clauseId));
        detail.put("retrievalLogId", retrievalLogId == null ? null : String.valueOf(retrievalLogId));
        detail.put("reason", reason);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RETRIEVAL_FEEDBACK_CREATED, userId,
                actor.username(), "RETRIEVAL_FEEDBACK", String.valueOf(feedbackId),
                "提交检索候选反馈（" + reason + "）", detail));
        return new FeedbackCreatedDto(String.valueOf(feedbackId), "PENDING");
    }

    /** GET /api/retrieval/feedback：分页查询（非 ADMIN 强制 mine=true；ADMIN 默认全部）。 */
    @Transactional(readOnly = true)
    public PageResponse<FeedbackDto> list(Boolean mine, String stateRaw, Integer page, Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());
        boolean isAdmin = actor.roles() != null && actor.roles().contains("ADMIN");
        boolean mineOnly = !isAdmin || Boolean.TRUE.equals(mine);

        String state = null;
        if (stateRaw != null && !stateRaw.isBlank()) {
            state = stateRaw.trim().toUpperCase(Locale.ROOT);
            if (!STATES.contains(state)) {
                throw new ApiException(ErrorCode.RET_1001, "state 非法",
                        List.of(new FieldErrorItem("state", stateRaw, "state 非法，取值：PENDING / ACCEPTED / REJECTED")));
            }
        }
        PageQuery query = PageQuery.of(page, pageSize);
        Long createdBy = mineOnly ? userId : null;
        long total = feedbackRepository.count(createdBy, state);
        List<FeedbackDto> items = total == 0 ? List.of()
                : feedbackRepository.search(createdBy, state, query.pageSize(), query.offset()).stream()
                        .map(FeedbackAppService::toDto).toList();
        return PageResponse.of(items, query, total);
    }

    private static FeedbackDto toDto(FeedbackRow row) {
        return new FeedbackDto(
                String.valueOf(row.id()),
                row.retrievalLogId() == null ? null : String.valueOf(row.retrievalLogId()),
                String.valueOf(row.clauseId()),
                row.reason(),
                row.note(),
                row.state(),
                row.createdBy() == null ? null : String.valueOf(row.createdBy()),
                displayTime(row.createdAt()),
                displayTime(row.handledAt()));
    }

    private static OffsetDateTime displayTime(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(DISPLAY_OFFSET);
    }

    /** 严格十进制整数（可带负号，用于让 -1/abc 走“不存在”分支）；不合法返回 null。 */
    private static Long parseLongStrict(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty() || trimmed.length() > 19) {
            return null;
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
