package com.sae.retrieval.app;

import com.sae.ai.api.AiGateway;
import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.batch.api.JobDto;
import com.sae.batch.api.JobService;
import com.sae.batch.api.JobTypes;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.kb.api.ScopeStats;
import com.sae.kb.api.SearchFilter;
import com.sae.retrieval.api.dto.IndexRequest;
import com.sae.retrieval.api.dto.IndexStatusDto;
import com.sae.retrieval.domain.Glossary;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 检索索引管理（仅 ADMIN）：状态查询与提交 KB_INDEX 重建任务（契约 §3.4）。
 */
@Service
public class RetrievalIndexService {

    private static final Logger log = LoggerFactory.getLogger(RetrievalIndexService.class);

    /** 状态统计用的全量过滤：全部已发布且现行的版本、含未官方核验的自定义标准。 */
    private static final SearchFilter FULL_SCOPE = new SearchFilter(null, null, null, false, false, true);

    private final AiGateway aiGateway;
    private final KbRetrievalPort kbPort;
    private final JobService jobService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder audit;
    private final Glossary glossary;

    public RetrievalIndexService(AiGateway aiGateway, KbRetrievalPort kbPort, JobService jobService,
                                 CurrentUserProvider currentUserProvider, AuditRecorder audit, Glossary glossary) {
        this.aiGateway = aiGateway;
        this.kbPort = kbPort;
        this.jobService = jobService;
        this.currentUserProvider = currentUserProvider;
        this.audit = audit;
        this.glossary = glossary;
    }

    /** GET /api/retrieval/status：当前 AI 模式/模型、全量范围统计（indexedChunks 以当前 embeddingModelId 为准）、术语表词条数。 */
    @Transactional(readOnly = true)
    public IndexStatusDto status() {
        String embeddingModelId = aiGateway.embeddingModelId();
        String chatModelId = aiGateway.chatModelId();
        ScopeStats scope = kbPort.scopeStats(FULL_SCOPE, embeddingModelId);
        return new IndexStatusDto(aiGateway.mode(), embeddingModelId, chatModelId, scope.documents(),
                scope.versions(), scope.clauses(), scope.chunks(), scope.indexedChunks(), glossary.entryCount());
    }

    /**
     * POST /api/retrieval/index：提交 KB_INDEX 任务（幂等 key 由 Header 传入，可空）。
     *
     * <ul>
     *   <li>versionId 非空：必须为数字（否则 400 SAE-RET-1001）；版本不存在 → 404 SAE-RET-2001；
     *       非“已发布且现行的版本” → 409 SAE-KB-2003；payload {@code {versionId}}；</li>
     *   <li>否则（all=true 或缺省）：payload {@code {all:true}}（没有可索引版本时也提交，任务 0 条成功）；</li>
     *   <li>提交后写审计 RETRIEVAL_INDEX_REQUESTED，返回 JobDto（控制器回 202）。</li>
     * </ul>
     */
    @Transactional
    public JobDto requestIndex(IndexRequest request, String idempotencyKey) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        String versionIdRaw = request == null ? null : request.versionId();
        Map<String, Object> payload;
        String targetId;
        boolean all;
        if (versionIdRaw != null && !versionIdRaw.isBlank()) {
            long versionId;
            try {
                versionId = Long.parseLong(versionIdRaw.trim());
            } catch (NumberFormatException ex) {
                throw new ApiException(ErrorCode.RET_1001, "versionId 必须为数字",
                        List.of(new FieldErrorItem("versionId", versionIdRaw, "versionId 必须为数字")));
            }
            if (versionId <= 0) {
                throw new ApiException(ErrorCode.RET_1001, "versionId 必须为正整数",
                        List.of(new FieldErrorItem("versionId", versionIdRaw, "versionId 必须为正整数")));
            }
            if (!kbPort.versionExists(versionId)) {
                throw new ApiException(ErrorCode.RET_2001, "标准版本不存在：" + versionId);
            }
            if (kbPort.listIndexableVersions(versionId).isEmpty()) {
                throw new ApiException(ErrorCode.KB_2003, "该版本不是已发布的现行版本，不能建索引");
            }
            payload = Map.of("versionId", String.valueOf(versionId));
            targetId = String.valueOf(versionId);
            all = false;
        } else {
            payload = Map.of("all", true);
            targetId = "ALL";
            all = true;
        }
        JobDto job = jobService.submit(JobTypes.KB_INDEX, payload, idempotencyKey, actor);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("jobId", job.jobId());
        detail.put("jobType", job.type());
        detail.put("versionId", all ? null : targetId);
        detail.put("all", all);
        detail.put("idempotencyKey", idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RETRIEVAL_INDEX_REQUESTED,
                parseUserId(actor), actor.username(), "JOB", job.jobId(),
                "提交向量索引任务（" + (all ? "全部现行版本" : "版本 " + targetId) + "）", detail));
        log.info("向量索引任务已提交 jobId={} all={} versionId={} actor={}", job.jobId(), all,
                all ? null : targetId, actor.username());
        return job;
    }

    private static Long parseUserId(CurrentUser actor) {
        try {
            return actor == null || actor.userId() == null ? null : Long.valueOf(actor.userId());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
