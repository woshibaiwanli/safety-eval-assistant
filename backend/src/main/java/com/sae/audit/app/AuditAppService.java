package com.sae.audit.app;

import com.sae.audit.api.AuditEventDto;
import com.sae.audit.api.AuditQueryService;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.audit.api.AuditSearchQuery;
import com.sae.audit.infra.AuditEventRepository;
import com.sae.audit.infra.AuditEventRepository.InsertCommand;
import com.sae.audit.infra.AuditEventRepository.Row;
import com.sae.audit.infra.AuditEventRepository.SearchCriteria;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.api.ProblemBodies;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 审计写入与查询。
 *
 * <p>写入与业务处于同一事务（关键动作失败一起回滚）。detail 序列化为 JSONB；summary 截断到 255 字防止超长。</p>
 */
@Service
public class AuditAppService implements AuditRecorder, AuditQueryService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final int SUMMARY_MAX = 255;

    private final AuditEventRepository repository;
    private final ObjectMapper objectMapper;

    public AuditAppService(AuditEventRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    public void record(AuditRecord record) {
        String detailJson = (record.detail() == null || record.detail().isEmpty())
                ? null
                : objectMapper.writeValueAsString(record.detail());
        String summary = record.summary() == null ? "" : record.summary();
        if (summary.length() > SUMMARY_MAX) {
            summary = summary.substring(0, SUMMARY_MAX);
        }
        String traceId = MDC.get(ProblemBodies.TRACE_ID_MDC_KEY);
        repository.insert(new InsertCommand(
                record.category().name(),
                record.type(),
                record.actorId(),
                record.actorUsername(),
                record.targetType(),
                record.targetId(),
                summary,
                detailJson,
                traceId));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AuditEventDto> search(AuditSearchQuery query) {
        PageQuery page = query.page();
        SearchCriteria criteria = new SearchCriteria(
                query.category() == null ? null : query.category().name(),
                blankToNull(query.eventType()),
                query.actorId(),
                blankToNull(query.targetType()),
                blankToNull(query.targetId()),
                startOfDay(query.from()),
                startOfNextDay(query.to()),
                page.pageSize(),
                page.offset());
        long total = repository.count(criteria);
        List<AuditEventDto> items = total == 0
                ? List.of()
                : repository.search(criteria).stream().map(this::toDto).toList();
        return PageResponse.of(items, page, total);
    }

    private AuditEventDto toDto(Row row) {
        Object detail = (row.detailJson() == null || row.detailJson().isBlank())
                ? null
                : objectMapper.readTree(row.detailJson());
        return new AuditEventDto(
                String.valueOf(row.id()),
                row.category(),
                row.type(),
                row.actorId(),
                row.actorUsername(),
                row.targetType(),
                row.targetId(),
                row.summary(),
                detail,
                row.traceId(),
                row.createdAt().withOffsetSameInstant(OffsetDateTime.now(ZONE).getOffset()));
    }

    private static OffsetDateTime startOfDay(LocalDate date) {
        return date == null ? null : date.atStartOfDay(ZONE).toOffsetDateTime();
    }

    /** to 为自然日（含端点）→ 取次日 0 点作为开区间上界。 */
    private static OffsetDateTime startOfNextDay(LocalDate date) {
        return date == null ? null : date.plusDays(1).atStartOfDay(ZONE).toOffsetDateTime();
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
