package com.sae.ai.app;

import com.sae.ai.api.AiCallService;
import com.sae.ai.api.AiPurpose;
import com.sae.ai.api.dto.AiCallDetailDto;
import com.sae.ai.api.dto.AiCallDto;
import com.sae.ai.infra.AiCallLogRepository;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * AI 调用记录查询用例（只读）。
 *
 * <p>权限：ADMIN 看全部；非 ADMIN 强制按 {@code actor_id = 当前用户} 过滤。详情接口对“非 UUID / 不存在 / 非本人（非 ADMIN）”
 * 统一返回 404 SAE-AI-4006（不暴露记录是否存在）。列表的 purpose / status 非法枚举返回 400 SAE-SYS-1001（fieldErrors）。</p>
 */
@Service
public class AiCallQueryAppService implements AiCallService {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);
    private static final Set<String> STATUSES = Set.of(
            "RUNNING", "SUCCEEDED", "FAILED", "TIMEOUT", "REJECTED_INSUFFICIENT_EVIDENCE");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private final AiCallLogRepository logs;
    private final CurrentUserProvider currentUserProvider;

    public AiCallQueryAppService(AiCallLogRepository logs, CurrentUserProvider currentUserProvider) {
        this.logs = logs;
        this.currentUserProvider = currentUserProvider;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AiCallDto> list(String purposeRaw, String statusRaw, Integer page, Integer pageSize) {
        String purpose = parsePurpose(purposeRaw);
        String status = parseStatus(statusRaw);
        PageQuery query = PageQuery.of(page, pageSize);
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long actorFilter = isAdmin(actor) ? null : Long.parseLong(actor.userId());

        long total = logs.count(purpose, status, actorFilter);
        List<AiCallDto> items = total == 0
                ? List.of()
                : logs.search(purpose, status, actorFilter, query.pageSize(), query.offset()).stream()
                        .map(AiCallQueryAppService::toDto).toList();
        return PageResponse.of(items, query, total);
    }

    @Override
    @Transactional(readOnly = true)
    public AiCallDetailDto get(String aiCallId) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        if (aiCallId == null || !UUID_PATTERN.matcher(aiCallId).matches()) {
            throw notFound();
        }
        AiCallLogRepository.Row row = logs.findByAiCallId(aiCallId).orElseThrow(AiCallQueryAppService::notFound);
        if (!isAdmin(actor)) {
            Long actorId = row.actorId();
            if (actorId == null || !actorId.equals(Long.parseLong(actor.userId()))) {
                throw notFound();
            }
        }
        return toDetailDto(row);
    }

    private static String parsePurpose(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            return AiPurpose.valueOf(normalized).name();
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.SYS_1001, "purpose 取值非法：" + raw,
                    List.of(new FieldErrorItem("purpose", raw, "必须为 AiPurpose 枚举码（如 F1_MATCH / EMBED_QUERY / EMBED_DOC）")));
        }
    }

    private static String parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(normalized)) {
            throw new ApiException(ErrorCode.SYS_1001, "status 取值非法：" + raw,
                    List.of(new FieldErrorItem("status", raw, "必须为 SUCCEEDED / FAILED / TIMEOUT / RUNNING / REJECTED_INSUFFICIENT_EVIDENCE")));
        }
        return normalized;
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static ApiException notFound() {
        return new ApiException(ErrorCode.AI_4006, "AI 调用记录不存在或无权访问");
    }

    private static AiCallDto toDto(AiCallLogRepository.Row r) {
        return new AiCallDto(
                r.aiCallId(),
                r.purpose(),
                r.actorId(),
                r.modelName(),
                r.promptKey(),
                r.promptVersion(),
                r.status(),
                r.cacheHit(),
                r.retryCount(),
                r.promptTokens(),
                r.completionTokens(),
                r.totalTokens(),
                r.durationMs(),
                r.errorCode(),
                r.refType(),
                r.refId(),
                displayTime(r.createdAt()));
    }

    private static AiCallDetailDto toDetailDto(AiCallLogRepository.Row r) {
        return new AiCallDetailDto(
                r.aiCallId(),
                r.purpose(),
                r.actorId(),
                r.modelName(),
                r.promptKey(),
                r.promptVersion(),
                r.status(),
                r.cacheHit(),
                r.retryCount(),
                r.promptTokens(),
                r.completionTokens(),
                r.totalTokens(),
                r.durationMs(),
                r.errorCode(),
                r.refType(),
                r.refId(),
                displayTime(r.createdAt()),
                r.requestExcerpt(),
                r.responseExcerpt(),
                r.errorMessage(),
                r.traceId());
    }

    private static OffsetDateTime displayTime(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
