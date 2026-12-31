package com.sae.kb.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.batch.api.JobDto;
import com.sae.batch.api.JobPermanentException;
import com.sae.batch.api.JobService;
import com.sae.batch.api.JobTypes;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.file.api.FileDto;
import com.sae.file.api.FileKind;
import com.sae.file.api.FileMeta;
import com.sae.file.api.FileService;
import com.sae.kb.api.dto.ApplyTagsRequest;
import com.sae.kb.api.dto.ApplyTagsResult;
import com.sae.kb.api.dto.CreateDocumentRequest;
import com.sae.kb.api.dto.CreateVersionRequest;
import com.sae.kb.api.dto.DeactivatePreviewDto;
import com.sae.kb.api.dto.DeactivateResultDto;
import com.sae.kb.api.dto.DocumentDetailDto;
import com.sae.kb.api.dto.DocumentDto;
import com.sae.kb.api.dto.PublishCheckDto;
import com.sae.kb.api.dto.UpdateDocumentRequest;
import com.sae.kb.api.dto.UpdateVersionRequest;
import com.sae.kb.api.dto.VersionDto;
import com.sae.kb.domain.CheckResult;
import com.sae.kb.domain.ChunkDraft;
import com.sae.kb.domain.ChunkSplitter;
import com.sae.kb.domain.ClauseNumbering;
import com.sae.kb.domain.ClauseStatus;
import com.sae.kb.domain.ClauseView;
import com.sae.kb.domain.DeactivateAction;
import com.sae.kb.domain.DocumentEffectStatus;
import com.sae.kb.domain.DocumentMeta;
import com.sae.kb.domain.ParseState;
import com.sae.kb.domain.ParsedClause;
import com.sae.kb.domain.PublishChecklist;
import com.sae.kb.domain.SourceType;
import com.sae.kb.domain.TextHashing;
import com.sae.kb.domain.VersionEffectStatus;
import com.sae.kb.domain.VersionMeta;
import com.sae.kb.infra.KbChunkRepository;
import com.sae.kb.infra.KbClauseRepository;
import com.sae.kb.infra.KbClauseRepository.ClauseRow;
import com.sae.kb.infra.KbJson;
import com.sae.kb.infra.StandardDocumentRepository;
import com.sae.kb.infra.StandardDocumentRepository.CurrentVersionRow;
import com.sae.kb.infra.StandardDocumentRepository.DocumentRow;
import com.sae.kb.infra.StandardDocumentRepository.DocumentSummary;
import com.sae.kb.infra.StandardDocumentRepository.ListCriteria;
import com.sae.kb.infra.StandardVersionRepository;
import com.sae.kb.infra.StandardVersionRepository.VersionRow;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 标准知识库用例服务：题录/版本 CRUD、上传绑定、解析提交与回写、发布校验与发布、停用/替代、重建切片、批量标签。
 *
 * <p>权限口径：写操作仅 ADMIN（控制器 @PreAuthorize），读操作登录即可；非 ADMIN 只能看到已发布过的版本/题录，
 * 未发布一律 404 SAE-KB-2001（越权与不存在不区分）。</p>
 *
 * <p>状态机：版本 DRAFT --publish--> EFFECTIVE(current) --新版本发布--> SUPERSEDED / --deactivate--> REPEALED|SUPERSEDED；
 * 已发布版本不可再编辑条款/版本信息/重新解析（409 SAE-KB-2003）。</p>
 *
 * <p>事务：所有写方法 @Transactional，读方法 @Transactional(readOnly = true)；解析任务在 worker 线程执行，
 * 通过本类的 {@link #markParsing}/{@link #replaceParsedClauses}/{@link #markParseFailed}/{@link #rebuildChunks}
 * （均为独立事务方法，经 Spring 代理调用）逐步落库。</p>
 */
@Service
public class StandardAppService {

    private static final Logger log = LoggerFactory.getLogger(StandardAppService.class);
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    /** 发布校验令牌有效期（一次性，发布时消费）。 */
    static final Duration PUBLISH_TOKEN_TTL = Duration.ofMinutes(30);
    /** 停用/替代确认令牌有效期（契约：300 秒）。 */
    static final Duration DEACTIVATE_TOKEN_TTL = Duration.ofSeconds(300);

    private final StandardDocumentRepository documents;
    private final StandardVersionRepository versions;
    private final KbClauseRepository clauses;
    private final KbChunkRepository chunks;
    private final KbJson kbJson;
    private final FileService fileService;
    private final JobService jobService;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUserProvider;
    private final TokenStore tokens;

    public StandardAppService(StandardDocumentRepository documents, StandardVersionRepository versions,
                              KbClauseRepository clauses, KbChunkRepository chunks, KbJson kbJson,
                              FileService fileService, JobService jobService, AuditRecorder audit,
                              CurrentUserProvider currentUserProvider, TokenStore tokens) {
        this.documents = documents;
        this.versions = versions;
        this.clauses = clauses;
        this.chunks = chunks;
        this.kbJson = kbJson;
        this.fileService = fileService;
        this.jobService = jobService;
        this.audit = audit;
        this.currentUserProvider = currentUserProvider;
        this.tokens = tokens;
    }

    /** 重建切片结果（reindex 任务写回 job.result 用）。 */
    public record ReindexOutcome(int clauseCount, int chunkCount, String indexVersion) {
    }

    // ================================================================== 文档（题录）

    /** 文档列表：ADMIN 全部未删除题录；非 ADMIN 仅已发布/已停用的题录（默认仅生效中，includeInactive 含废止/替代）。 */
    @Transactional(readOnly = true)
    public PageResponse<DocumentDto> list(String keyword, String sourceType, String effectStatus,
                                          Boolean includeInactive, Integer page, Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        PageQuery query = PageQuery.of(page, pageSize);
        String sourceFilter = parseSourceTypeFilter(sourceType);
        String effectFilter = parseEffectStatusFilter(effectStatus);
        boolean admin = isAdmin(actor);
        boolean include = Boolean.TRUE.equals(includeInactive);
        ListCriteria criteria = new ListCriteria(admin, keyword, sourceFilter, effectFilter, include,
                query.pageSize(), query.offset());
        long total = documents.count(criteria);
        if (total == 0) {
            return PageResponse.of(List.of(), query, 0);
        }
        List<DocumentDto> items = documents.search(criteria).stream()
                .map(KbMappers::toDocumentSummaryDto)
                .toList();
        return PageResponse.of(items, query, total);
    }

    /** 文档详情：题录 + 版本列表（versionNo 倒序）；非 ADMIN 看不到草稿题录，也看不到未发布版本。 */
    @Transactional(readOnly = true)
    public DocumentDetailDto getDocument(long docId) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        DocumentRow doc = requireDocument(docId);
        boolean admin = isAdmin(actor);
        if (!admin && doc.lifecycleState() == com.sae.kb.domain.LifecycleState.DRAFT) {
            throw documentNotFound(docId);
        }
        List<VersionRow> versionRows = admin
                ? versions.findByDocumentId(docId)
                : versions.findPublishedByDocumentId(docId);
        List<VersionDto> versionDtos = versionRows.stream().map(this::toVersionDto).toList();
        return new DocumentDetailDto(toDocumentDto(doc), versionDtos);
    }

    /** 新建标准题录（仅 ADMIN；CUSTOM 一律未官方核验；初始 lifecycle=DRAFT、effect=NOT_EFFECTIVE）。 */
    @Transactional
    public DocumentDto createDocument(CreateDocumentRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        String name = KbMappers.checkText(errors, "name", request.name(), 255, true, "标准名称");
        String standardNo = KbMappers.checkText(errors, "standardNo", request.standardNo(), 64, true, "标准编号");
        String issuingBody = KbMappers.checkText(errors, "issuingBody", request.issuingBody(), 128, false, "发布机构");
        LocalDate publishDate = KbMappers.parseDate(errors, "publishDate", request.publishDate(), "发布日期");
        LocalDate effectiveDate = KbMappers.parseDate(errors, "effectiveDate", request.effectiveDate(), "实施日期");
        String standardLevel = request.standardLevel() == null || request.standardLevel().isBlank()
                ? "DEMO" : KbMappers.checkText(errors, "standardLevel", request.standardLevel(), 32, false, "标准层级");
        String industryCode = request.industryCode() == null
                ? "" : KbMappers.checkText(errors, "industryCode", request.industryCode(), 64, false, "行业代码");
        String scope = request.scope() == null
                ? "" : KbMappers.checkText(errors, "scope", request.scope(), 2000, false, "适用范围");
        String sourceUrl = request.sourceUrl() == null
                ? "" : KbMappers.checkText(errors, "sourceUrl", request.sourceUrl(), 500, false, "来源链接");
        SourceType sourceType = parseSourceType(errors, request.sourceType());
        throwIfErrors(errors, "标准题录字段校验失败");

        if (documents.existsByStandardNo(standardNo, null)) {
            throw duplicateStandardNo(standardNo);
        }
        DocumentRow created;
        try {
            created = documents.insert(name, standardNo, issuingBody == null ? "" : issuingBody, publishDate,
                    effectiveDate, standardLevel == null ? "DEMO" : standardLevel, industryCode == null ? "" : industryCode,
                    scope == null ? "" : scope, sourceUrl == null ? "" : sourceUrl, sourceType,
                    sourceType == SourceType.CUSTOM, userId);
        } catch (DuplicateKeyException ex) {
            throw duplicateStandardNo(standardNo);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("standardNo", created.standardNo());
        detail.put("name", created.name());
        detail.put("sourceType", created.sourceType().name());
        detail.put("isCustomUnverified", created.isCustomUnverified());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_DOCUMENT_CREATED,
                userId, actor.username(), "STANDARD_DOCUMENT", String.valueOf(created.id()),
                truncate("新建标准题录 " + created.name() + "（" + created.standardNo() + "）", 255), detail));
        return toDocumentDto(created);
    }

    /** 修改标准题录（null=不改；标准编号重复 → KB_1002；乐观锁冲突 → KB_2006 + currentVersion）。 */
    @Transactional
    public DocumentDto updateDocument(long docId, int expectedVersion, UpdateDocumentRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        DocumentRow current = requireDocument(docId);
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        String name = request.name() == null ? current.name()
                : KbMappers.checkText(errors, "name", request.name(), 255, true, "标准名称");
        String standardNo = request.standardNo() == null ? current.standardNo()
                : KbMappers.checkText(errors, "standardNo", request.standardNo(), 64, true, "标准编号");
        String issuingBody = request.issuingBody() == null ? current.issuingBody()
                : KbMappers.checkText(errors, "issuingBody", request.issuingBody(), 128, false, "发布机构");
        LocalDate publishDate = request.publishDate() == null ? current.publishDate()
                : KbMappers.parseDate(errors, "publishDate", request.publishDate(), "发布日期");
        LocalDate effectiveDate = request.effectiveDate() == null ? current.effectiveDate()
                : KbMappers.parseDate(errors, "effectiveDate", request.effectiveDate(), "实施日期");
        String standardLevel = request.standardLevel() == null ? current.standardLevel()
                : KbMappers.checkText(errors, "standardLevel", request.standardLevel(), 32, false, "标准层级");
        String industryCode = request.industryCode() == null ? current.industryCode()
                : KbMappers.checkText(errors, "industryCode", request.industryCode(), 64, false, "行业代码");
        String scope = request.scope() == null ? current.scope()
                : KbMappers.checkText(errors, "scope", request.scope(), 2000, false, "适用范围");
        String sourceUrl = request.sourceUrl() == null ? current.sourceUrl()
                : KbMappers.checkText(errors, "sourceUrl", request.sourceUrl(), 500, false, "来源链接");
        throwIfErrors(errors, "标准题录字段校验失败");

        if (!standardNo.equals(current.standardNo()) && documents.existsByStandardNo(standardNo, docId)) {
            throw duplicateStandardNo(standardNo);
        }
        Optional<DocumentRow> updated;
        try {
            updated = documents.update(docId, expectedVersion, name, standardNo,
                    issuingBody == null ? "" : issuingBody, publishDate, effectiveDate,
                    standardLevel == null ? "" : standardLevel, industryCode == null ? "" : industryCode,
                    scope == null ? "" : scope, sourceUrl == null ? "" : sourceUrl, userId);
        } catch (DuplicateKeyException ex) {
            throw duplicateStandardNo(standardNo);
        }
        if (updated.isEmpty()) {
            DocumentRow latest = requireDocument(docId);
            throw ApiException.conflict(ErrorCode.KB_2006, "标准题录已被他人修改，请刷新后重试", latest.version());
        }
        DocumentRow saved = updated.get();
        Map<String, Object> diff = new LinkedHashMap<>();
        addIfChanged(diff, "name", current.name(), saved.name());
        addIfChanged(diff, "standardNo", current.standardNo(), saved.standardNo());
        addIfChanged(diff, "issuingBody", current.issuingBody(), saved.issuingBody());
        addIfChanged(diff, "publishDate", current.publishDate(), saved.publishDate());
        addIfChanged(diff, "effectiveDate", current.effectiveDate(), saved.effectiveDate());
        addIfChanged(diff, "standardLevel", current.standardLevel(), saved.standardLevel());
        addIfChanged(diff, "industryCode", current.industryCode(), saved.industryCode());
        addIfChanged(diff, "scope", current.scope(), saved.scope());
        addIfChanged(diff, "sourceUrl", current.sourceUrl(), saved.sourceUrl());
        if (!diff.isEmpty()) {
            audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_DOCUMENT_UPDATED,
                    userId, actor.username(), "STANDARD_DOCUMENT", String.valueOf(docId),
                    truncate("修改标准题录 " + saved.name() + "：" + String.join("/", diff.keySet()), 255), diff));
        }
        return toDocumentDto(saved);
    }

    // ================================================================== 版本

    /** 新建草稿版本：同题录已有草稿 → 409 KB_2003；可基于已发布版本复制条款；version_no 递增。 */
    @Transactional
    public VersionDto createVersion(long docId, CreateVersionRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        DocumentRow doc = requireDocument(docId);
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        String versionLabel = KbMappers.checkText(errors, "versionLabel", request.versionLabel(), 64, true, "版本标识");
        LocalDate effectiveDate = request.effectiveDate() == null ? doc.effectiveDate()
                : KbMappers.parseDate(errors, "effectiveDate", request.effectiveDate(), "实施日期");
        Long basedOnId = KbMappers.parseLong(errors, "basedOnVersionId", request.basedOnVersionId(), "依据版本 id");
        throwIfErrors(errors, "标准版本字段校验失败");

        if (versions.findDraftByDocument(docId).isPresent()) {
            throw new ApiException(ErrorCode.KB_2003, "该标准已有待发布的草稿版本，请先发布或继续编辑该草稿");
        }
        if (versions.existsLabel(docId, versionLabel)) {
            throw duplicateVersionLabel(versionLabel);
        }
        VersionRow basedOn = null;
        if (basedOnId != null) {
            basedOn = versions.findById(basedOnId).orElse(null);
            if (basedOn == null || basedOn.documentId() != docId) {
                throw new ApiException(ErrorCode.KB_1004, "依据版本不存在或不属于当前标准",
                        List.of(new FieldErrorItem("basedOnVersionId", request.basedOnVersionId(), "依据版本不存在或不属于当前标准")));
            }
            if (basedOn.publishedAt() == null || basedOn.effectStatus() == VersionEffectStatus.DRAFT) {
                throw new ApiException(ErrorCode.KB_1004, "只能基于已发布的版本创建新版本",
                        List.of(new FieldErrorItem("basedOnVersionId", request.basedOnVersionId(), "只能基于已发布的版本创建新版本")));
            }
        }
        int versionNo = versions.maxVersionNo(docId) + 1;
        VersionRow created;
        try {
            created = versions.insert(docId, versionLabel, versionNo, doc.isCustomUnverified(), effectiveDate,
                    basedOnId, userId);
        } catch (DuplicateKeyException ex) {
            throw duplicateVersionLabel(versionLabel);
        }
        int copied = 0;
        if (basedOn != null) {
            copied = clauses.copyClauses(basedOn.id(), created.id(), docId, userId);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("documentId", String.valueOf(docId));
        detail.put("standardNo", doc.standardNo());
        detail.put("versionLabel", versionLabel);
        detail.put("versionNo", versionNo);
        detail.put("basedOnVersionId", basedOnId == null ? null : String.valueOf(basedOnId));
        detail.put("copiedClauses", copied);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_VERSION_CREATED,
                userId, actor.username(), "STANDARD_VERSION", String.valueOf(created.id()),
                truncate("新建标准版本 " + doc.standardNo() + " " + versionLabel, 255), detail));
        return toVersionDto(created);
    }

    /** 版本详情：非 ADMIN 且未发布 → 404 KB_2001。 */
    @Transactional(readOnly = true)
    public VersionDto getVersion(long vid) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        assertCanReadVersion(version, actor);
        return toVersionDto(version);
    }

    /** 修改草稿版本信息（核对人/核对日期/实施日期/发布备注）：仅 DRAFT；乐观锁冲突 → KB_2006。 */
    @Transactional
    public VersionDto updateVersion(long vid, int expectedVersion, UpdateVersionRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        VersionRow current = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (current.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许修改版本信息（仅草稿版本可修改）");
        }
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        String reviewerName = request.reviewerName() == null ? current.reviewerName()
                : KbMappers.checkText(errors, "reviewerName", request.reviewerName(), 64, false, "核对人");
        LocalDate reviewerDate = request.reviewerDate() == null ? current.reviewerDate()
                : KbMappers.parseDate(errors, "reviewerDate", request.reviewerDate(), "核对日期");
        LocalDate effectiveDate = request.effectiveDate() == null ? current.effectiveDate()
                : KbMappers.parseDate(errors, "effectiveDate", request.effectiveDate(), "实施日期");
        String note = request.note() == null ? current.publishedNote()
                : KbMappers.checkText(errors, "note", request.note(), 500, false, "发布备注");
        throwIfErrors(errors, "标准版本字段校验失败");

        Optional<VersionRow> updated = versions.updateDraftFields(vid, expectedVersion,
                reviewerName == null ? "" : reviewerName, reviewerDate, effectiveDate,
                note == null ? "" : note, userId);
        if (updated.isEmpty()) {
            VersionRow latest = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
            if (latest.effectStatus() != VersionEffectStatus.DRAFT) {
                throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许修改版本信息（仅草稿版本可修改）");
            }
            throw ApiException.conflict(ErrorCode.KB_2006, "标准版本已被他人修改，请刷新后重试", latest.version());
        }
        VersionRow saved = updated.get();
        Map<String, Object> detail = new LinkedHashMap<>();
        addIfChanged(detail, "reviewerName", current.reviewerName(), saved.reviewerName());
        addIfChanged(detail, "reviewerDate", current.reviewerDate(), saved.reviewerDate());
        addIfChanged(detail, "effectiveDate", current.effectiveDate(), saved.effectiveDate());
        addIfChanged(detail, "note", current.publishedNote(), saved.publishedNote());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_VERSION_UPDATED,
                userId, actor.username(), "STANDARD_VERSION", String.valueOf(vid),
                truncate("修改标准版本信息：" + saved.versionLabel(), 255), detail));
        return toVersionDto(saved);
    }

    // ================================================================== 上传 / 解析

    /**
     * 上传前校验：版本必须存在且为草稿（非 DRAFT → KB_2003；在落盘前拦截，避免白白写文件）。
     */
    @Transactional(readOnly = true)
    public void assertDraftVersionForUpload(long vid) {
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许上传源文件（仅草稿版本可上传）");
        }
    }

    /**
     * 绑定已上传的源文件（独立事务，单条 UPDATE）：写 source_*、重置 parse_state='NOT_PARSED'、清解析错误、version+1。
     * 由 {@link KbUploadService} 在 FileService.upload 成功后调用（跨 Bean 调用使 @Transactional 生效）。
     */
    @Transactional
    public VersionRow bindUploadedFile(long vid, FileDto file) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许上传源文件（仅草稿版本可上传）");
        }
        long fileId = Long.parseLong(file.fileId());
        return versions.bindSource(vid, fileId, file.fileName(), file.sha256(), file.pageCount(),
                        ParseState.NOT_PARSED, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.KB_2003, "当前版本状态不允许上传源文件（仅草稿版本可上传）"));
    }

    /**
     * 提交解析：版本必须 DRAFT；文件必须存在（404 FILE_2001）且为 STANDARD_DOC 的 pdf/docx（否则 FILE_1001）；
     * 绑定 source 字段并置 parse_state='QUEUED'；提交 KB_PARSE 任务；同事务写审计 KB_PARSE_SUBMITTED。
     */
    @Transactional
    public JobDto submitParse(long vid, String fileIdRaw, String idempotencyKey) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许解析（仅草稿版本可解析）");
        }
        if (fileIdRaw == null || fileIdRaw.isBlank()) {
            throw new ApiException(ErrorCode.KB_1004, "解析请求缺少 fileId",
                    List.of(FieldErrorItem.of("fileId", "fileId 必填（数字字符串）")));
        }
        long fileId;
        try {
            fileId = Long.parseLong(fileIdRaw.trim());
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.KB_1004, "fileId 必须是数字字符串",
                    List.of(new FieldErrorItem("fileId", fileIdRaw, "fileId 必须是数字字符串")));
        }
        // 不存在 → FileService 抛 404 SAE-FILE-2001
        FileMeta meta = fileService.require(fileId);
        if (meta.kind() != FileKind.STANDARD_DOC) {
            throw new ApiException(ErrorCode.FILE_1001, "解析只接受 STANDARD_DOC 类型文件",
                    List.of(new FieldErrorItem("fileId", fileIdRaw, "解析只接受 STANDARD_DOC 类型文件")));
        }
        String extension = meta.extension() == null ? "" : meta.extension().toLowerCase(Locale.ROOT);
        if (!"pdf".equals(extension) && !"docx".equals(extension)) {
            throw new ApiException(ErrorCode.FILE_1001, "解析只接受 PDF/DOCX 文件",
                    List.of(new FieldErrorItem("fileId", fileIdRaw, "解析只接受 PDF/DOCX 文件")));
        }
        versions.bindSource(vid, fileId, meta.originalName(), meta.sha256(), meta.pageCount(), ParseState.QUEUED, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.KB_2003, "当前版本状态不允许解析（仅草稿版本可解析）"));
        JobDto job = jobService.submit(JobTypes.KB_PARSE,
                Map.of("versionId", String.valueOf(vid), "fileId", String.valueOf(fileId)), idempotencyKey, actor);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(vid));
        detail.put("fileId", String.valueOf(fileId));
        detail.put("fileName", meta.originalName());
        detail.put("jobId", job.jobId());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_PARSE_SUBMITTED,
                userId, actor.username(), "STANDARD_VERSION", String.valueOf(vid),
                truncate("提交标准解析：" + meta.originalName(), 255), detail));
        return job;
    }

    /**
     * 解析任务开始：parse_state='PARSING'（独立事务）。
     *
     * @throws JobPermanentException 版本不存在（SAE-KB-2001）或已非草稿/已发布（SAE-KB-2003）
     */
    @Transactional
    public VersionRow markParsing(long versionId) {
        Optional<VersionRow> parsing = versions.markParsing(versionId);
        if (parsing.isPresent()) {
            return parsing.get();
        }
        VersionRow latest = versions.findById(versionId).orElse(null);
        if (latest == null) {
            throw new JobPermanentException("SAE-KB-2001", "标准版本不存在：" + versionId);
        }
        throw new JobPermanentException("SAE-KB-2003", "版本已发布，不能重新解析");
    }

    /**
     * 解析成功回写（独立事务）：软删旧条款 → 插入新条款（clauseNo 重复的后续条目跳过，避免撞唯一索引）→
     * 重排 sort_no → version.parse_state='PARSED' / 清错误 / 回写页数 → 写审计 KB_PARSE_FINISHED。
     *
     * @return 实际插入的条款数
     */
    @Transactional
    public int replaceParsedClauses(long versionId, List<ParsedClause> parsed, int pageCount) {
        VersionRow version = versions.findById(versionId)
                .orElseThrow(() -> new JobPermanentException("SAE-KB-2001", "标准版本不存在：" + versionId));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new JobPermanentException("SAE-KB-2003", "版本已发布，不能重新解析");
        }
        DocumentRow doc = documents.findById(version.documentId())
                .orElseThrow(() -> new JobPermanentException("SAE-JOB-4001", "标准题录不存在：" + version.documentId()));
        clauses.softDeleteByVersion(versionId, null);
        String industryCode = doc.industryCode() == null ? "" : doc.industryCode();
        Set<String> seenClauseNos = new HashSet<>();
        int inserted = 0;
        for (ParsedClause clause : parsed) {
            String clauseNo = clause.clauseNo() == null ? "" : clause.clauseNo().trim();
            if (clauseNo.isEmpty() || !seenClauseNos.add(clauseNo) || inserted >= 2000) {
                continue;
            }
            inserted++;
            clauses.insert(versionId, doc.id(), clauseNo, ClauseNumbering.pathOf(clauseNo),
                    clause.title() == null ? "" : clause.title(), clause.textContent(),
                    TextHashing.sha256Hex(clause.textContent()), ClauseNumbering.levelOf(clauseNo),
                    clause.mandatory(), industryCode, List.of(), clause.anchors(), ClauseStatus.DRAFT, null,
                    inserted, null);
        }
        clauses.renumber(versionId);
        versions.markParsed(versionId, pageCount);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(versionId));
        detail.put("pageCount", pageCount);
        detail.put("clauseCount", inserted);
        detail.put("outcome", "PARSED");
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_PARSE_FINISHED,
                null, "system", "STANDARD_VERSION", String.valueOf(versionId),
                truncate("解析完成：共 " + inserted + " 条条款（" + pageCount + " 页）", 255), detail));
        log.info("解析完成 versionId={} pageCount={} clauseCount={}", versionId, pageCount, inserted);
        return inserted;
    }

    /**
     * 解析失败回写（独立事务）：parse_state='FAILED' + 错误码/原因；**保留版本已有条款**（若是在替换前失败，旧条款仍在）；
     * 写审计 KB_PARSE_FINISHED（失败）。
     */
    @Transactional
    public void markParseFailed(long versionId, String errorCode, String reason) {
        String message = KbMappers.truncate(reason == null ? "解析失败" : reason, 500);
        versions.markParseFailed(versionId, errorCode, message);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(versionId));
        detail.put("errorCode", errorCode);
        detail.put("reason", message);
        detail.put("outcome", "FAILED");
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_PARSE_FINISHED,
                null, "system", "STANDARD_VERSION", String.valueOf(versionId),
                truncate("解析失败：" + message, 255), detail));
        log.warn("解析失败 versionId={} errorCode={} reason={}", versionId, errorCode, message);
    }

    // ================================================================== 发布校验 / 发布

    /** 发布前校验（不修改数据）：仅 DRAFT；签发一次性 checkToken（30 分钟）。 */
    @Transactional(readOnly = true)
    public PublishCheckDto publishCheck(long vid) {
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许发布前校验（仅草稿版本可校验）");
        }
        DocumentRow doc = requireDocument(version.documentId());
        List<ClauseRow> clauseRows = clauses.listByVersion(vid);
        CheckResult result = evaluate(doc, version, clauseRows);
        String token = tokens.issue("publish:" + vid, PUBLISH_TOKEN_TTL, Map.of());
        return new PublishCheckDto(result.passed(), clauseRows.size(),
                KbMappers.toCheckItemDtos(result.blockers()), KbMappers.toCheckItemDtos(result.warnings()),
                token, tokens.expiresAt(token));
    }

    /**
     * 发布草稿版本：消费一次性 checkToken → 复检校验清单 → 固化 snapshot → 旧当前版本置 SUPERSEDED（条款 INVALID、切片
     * SUPERSEDED）→ 本版本置 EFFECTIVE + is_current、条款 CURRENT、重建切片（物理删旧插新）→ 题录 PUBLISHED/EFFECTIVE → 审计。
     */
    @Transactional
    public VersionDto publish(long vid, String checkToken, String note) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许发布（仅草稿版本可发布）");
        }
        String cleanedNote = note == null ? "" : note.trim();
        if (cleanedNote.length() > 500) {
            throw new ApiException(ErrorCode.KB_1004, "发布备注不能超过 500 字",
                    List.of(new FieldErrorItem("note", note, "发布备注不能超过 500 字")));
        }
        if (checkToken == null || checkToken.isBlank()) {
            throw new ApiException(ErrorCode.KB_1003, "校验令牌无效或已过期，请重新执行发布前校验");
        }
        Map<String, String> tokenPayload = tokens.consume("publish:" + vid, checkToken);
        if (tokenPayload == null) {
            throw new ApiException(ErrorCode.KB_1003, "校验令牌无效或已过期，请重新执行发布前校验");
        }
        DocumentRow doc = requireDocument(version.documentId());
        List<ClauseRow> clauseRows = clauses.listByVersion(vid);
        CheckResult result = evaluate(doc, version, clauseRows);
        if (!result.passed()) {
            List<FieldErrorItem> fieldErrors = result.blockers().stream()
                    .map(b -> new FieldErrorItem(b.code(), b.clauseId() == null ? null : String.valueOf(b.clauseId()),
                            b.message()))
                    .toList();
            throw new ApiException(ErrorCode.KB_1003, "发布前校验未通过，共 " + result.blockers().size() + " 项阻塞",
                    fieldErrors);
        }

        // ① 旧当前版本（同题录、is_current、≠ 本版本）→ 已被替代（先释放唯一索引，再设置新当前版本）
        Long supersededVersionId = versions.findCurrentByDocument(doc.id())
                .filter(c -> c.id() != vid)
                .map(VersionRow::id)
                .orElse(null);
        if (supersededVersionId != null) {
            versions.supersedeCurrent(doc.id(), vid, userId);
            clauses.updateStatusByVersion(supersededVersionId, ClauseStatus.INVALID);
            chunks.updateEffectStatus(supersededVersionId, VersionEffectStatus.SUPERSEDED.name());
        }

        // ② 本版本条款转 CURRENT，并按 ChunkSplitter 重建切片（物理删旧插新）
        clauses.updateStatusByVersion(vid, ClauseStatus.CURRENT);
        List<ClauseRow> publishedClauses = clauses.listByVersion(vid);
        int chunkCount = rebuildChunksFor(version, doc, publishedClauses);

        // ③ 固化快照 + 更新版本（DRAFT → EFFECTIVE + is_current）
        String indexVersion = "kb-" + vid + "-" + Instant.now().getEpochSecond();
        OffsetDateTime publishedAt = OffsetDateTime.now(DISPLAY_OFFSET);
        Map<String, Object> snapshot = buildSnapshot(doc, version, publishedClauses, publishedAt, cleanedNote);
        String snapshotJson = kbJson.toJsonObject(snapshot);
        Optional<VersionRow> publishedOpt = versions.publish(vid, cleanedNote, userId, publishedClauses.size(),
                snapshotJson, indexVersion, chunkCount);
        if (publishedOpt.isEmpty()) {
            VersionRow latest = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
            if (latest.effectStatus() != VersionEffectStatus.DRAFT) {
                throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许发布（仅草稿版本可发布）");
            }
            throw new ApiException(ErrorCode.KB_2003, "发布失败：版本状态已变更，请刷新后重试");
        }
        VersionRow published = publishedOpt.get();

        // ④ 题录：已发布 + 生效
        documents.markPublished(doc.id());

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("standardNo", doc.standardNo());
        detail.put("versionLabel", version.versionLabel());
        detail.put("clauseCount", publishedClauses.size());
        detail.put("chunkCount", chunkCount);
        detail.put("indexVersion", indexVersion);
        detail.put("note", cleanedNote);
        detail.put("supersededVersionId", supersededVersionId == null ? null : String.valueOf(supersededVersionId));
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_VERSION_PUBLISHED,
                userId, actor.username(), "STANDARD_VERSION", String.valueOf(vid),
                truncate("发布标准版本 " + doc.standardNo() + " " + version.versionLabel()
                        + "（" + publishedClauses.size() + " 条条款，" + chunkCount + " 个切片）", 255), detail));
        log.info("标准版本已发布 versionId={} standardNo={} clauseCount={} chunkCount={}", vid, doc.standardNo(),
                publishedClauses.size(), chunkCount);

        // ⑤ 发布后自动提交向量索引任务（KB_INDEX）：幂等 key = 版本 + 索引版本，重复提交/重试返回同一任务；
        //    与发布同事务插入 job 行，提交后由 worker 领取（索引失败不影响本次发布结果）。
        jobService.submit(JobTypes.KB_INDEX, Map.of("versionId", String.valueOf(vid)),
                "kb-index-" + vid + "-" + indexVersion, actor);
        return toVersionDto(published);
    }

    // ================================================================== 停用 / 替代

    /** 停用/替代预览：版本必须 EFFECTIVE 且 is_current；签发一次性 confirmToken（300 秒，带 action/target）。 */
    @Transactional(readOnly = true)
    public DeactivatePreviewDto deactivatePreview(long vid, String actionRaw, String supersededRaw) {
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        DeactivateAction action = parseAction(actionRaw);
        if (version.effectStatus() != VersionEffectStatus.EFFECTIVE || !version.isCurrent()) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本不是生效中的当前版本，不能停用");
        }
        Long targetId = resolveSupersedeTarget(vid, action, supersededRaw);
        String targetStr = targetId == null ? "" : String.valueOf(targetId);
        String token = tokens.issue("deactivate:" + vid, DEACTIVATE_TOKEN_TTL,
                Map.of("action", action.name(), "target", targetStr));
        String effectAfter = action == DeactivateAction.DEPRECATE
                ? VersionEffectStatus.REPEALED.name() : VersionEffectStatus.SUPERSEDED.name();
        return new DeactivatePreviewDto(action.name(), String.valueOf(vid), effectAfter, 0, 0, List.of(),
                List.of("停用后该版本条款与切片默认不再返回，但历史引用仍可追溯"), token, tokens.expiresAt(token));
    }

    /**
     * 执行停用/替代：校验并消费 confirmToken（KB_2007）→ 版本置 REPEALED/SUPERSEDED（is_current=false）→
     * 条款 INVALID → 切片 effect_status 同步 → 题录 DISABLED + 同步效力状态 → 审计。
     */
    @Transactional
    public DeactivateResultDto deactivate(long vid, String confirmToken, String reason, String actionRaw,
                                          String supersededRaw) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (reason == null || reason.isBlank()) {
            throw new ApiException(ErrorCode.KB_1004, "停用原因不能为空",
                    List.of(FieldErrorItem.of("reason", "停用原因不能为空")));
        }
        String cleanedReason = reason.trim();
        if (cleanedReason.length() > 500) {
            throw new ApiException(ErrorCode.KB_1004, "停用原因不能超过 500 字",
                    List.of(new FieldErrorItem("reason", reason, "停用原因不能超过 500 字")));
        }
        DeactivateAction requestedAction = actionRaw == null || actionRaw.isBlank() ? null : parseAction(actionRaw);
        Long requestedTarget = null;
        if (supersededRaw != null && !supersededRaw.isBlank()) {
            try {
                requestedTarget = Long.parseLong(supersededRaw.trim());
            } catch (NumberFormatException ex) {
                throw new ApiException(ErrorCode.KB_1004, "supersededByVersionId 必须是数字字符串",
                        List.of(new FieldErrorItem("supersededByVersionId", supersededRaw, "必须是数字字符串")));
            }
        }
        if (confirmToken == null || confirmToken.isBlank()) {
            throw new ApiException(ErrorCode.KB_2007, "停用/替代确认令牌无效或已过期，请重新预览");
        }
        Map<String, String> payload = tokens.consume("deactivate:" + vid, confirmToken);
        if (payload == null) {
            throw new ApiException(ErrorCode.KB_2007, "停用/替代确认令牌无效或已过期，请重新预览");
        }
        DeactivateAction tokenAction;
        try {
            tokenAction = DeactivateAction.valueOf(payload.get("action"));
        } catch (RuntimeException ex) {
            throw new ApiException(ErrorCode.KB_2007, "停用/替代确认令牌无效，请重新预览");
        }
        String targetRaw = payload.get("target");
        Long tokenTarget = targetRaw == null || targetRaw.isBlank() ? null : Long.valueOf(targetRaw);
        if (requestedAction != null && requestedAction != tokenAction) {
            throw new ApiException(ErrorCode.KB_2007, "停用/替代确认令牌与请求动作不一致，请重新预览");
        }
        if (requestedTarget != null && !requestedTarget.equals(tokenTarget)) {
            throw new ApiException(ErrorCode.KB_2007, "停用/替代确认令牌与请求参数不一致，请重新预览");
        }
        if (version.effectStatus() != VersionEffectStatus.EFFECTIVE || !version.isCurrent()) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本不是生效中的当前版本，不能停用");
        }
        VersionRow target = null;
        Long targetId = null;
        if (tokenAction == DeactivateAction.SUPERSEDE) {
            if (tokenTarget == null) {
                throw new ApiException(ErrorCode.KB_2007, "停用/替代确认令牌缺少被替代版本，请重新预览");
            }
            target = versions.findById(tokenTarget).orElse(null);
            if (target == null || target.id() == vid
                    || target.effectStatus() != VersionEffectStatus.EFFECTIVE || !target.isCurrent()) {
                throw new ApiException(ErrorCode.KB_2007, "被替代版本已失效，请重新预览");
            }
            targetId = target.id();
        }
        DocumentRow doc = requireDocument(version.documentId());
        VersionEffectStatus newStatus = tokenAction == DeactivateAction.DEPRECATE
                ? VersionEffectStatus.REPEALED : VersionEffectStatus.SUPERSEDED;
        Optional<VersionRow> updated = versions.deactivate(vid, newStatus, targetId, userId);
        if (updated.isEmpty()) {
            throw new ApiException(ErrorCode.KB_2007, "版本状态已变化，请重新预览");
        }
        clauses.updateStatusByVersion(vid, ClauseStatus.INVALID);
        chunks.updateEffectStatus(vid, newStatus.name());
        DocumentEffectStatus docEffect = tokenAction == DeactivateAction.DEPRECATE
                ? DocumentEffectStatus.REPEALED : DocumentEffectStatus.SUPERSEDED;
        Long supersededDocumentId = target == null ? null : target.documentId();
        documents.markDeactivated(doc.id(), docEffect, supersededDocumentId);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("standardNo", doc.standardNo());
        detail.put("versionLabel", version.versionLabel());
        detail.put("action", tokenAction.name());
        detail.put("reason", cleanedReason);
        detail.put("supersededByVersionId", targetId == null ? null : String.valueOf(targetId));
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_VERSION_DEACTIVATED,
                userId, actor.username(), "STANDARD_VERSION", String.valueOf(vid),
                truncate("停用标准版本 " + doc.standardNo() + " " + version.versionLabel()
                        + "（" + tokenAction.name() + "）", 255), detail));
        return new DeactivateResultDto(toVersionDto(updated.get()), 0, 0);
    }

    // ================================================================== 重建切片（任务）

    /** 提交重建切片任务：版本必须 EFFECTIVE 且 is_current（否则 KB_2003）；payload `{versionId}`。 */
    @Transactional
    public JobDto reindex(long vid, String idempotencyKey) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.EFFECTIVE || !version.isCurrent()) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本不是生效中的当前版本，不能重建切片");
        }
        return jobService.submit(JobTypes.KB_REINDEX, Map.of("versionId", String.valueOf(vid)), idempotencyKey, actor);
    }

    /**
     * 重建切片（独立事务，由 KB_REINDEX 任务调用）：按当前未删除条款重新生成 kb_chunk（EFFECTIVE），
     * 回写 chunk_count 与 index_version，写审计 KB_VERSION_REINDEXED。
     *
     * @throws JobPermanentException 版本不存在（SAE-KB-2001）或已不是生效中的当前版本（SAE-KB-2003）
     */
    @Transactional
    public ReindexOutcome rebuildChunks(long versionId) {
        VersionRow version = versions.findById(versionId)
                .orElseThrow(() -> new JobPermanentException("SAE-KB-2001", "标准版本不存在：" + versionId));
        if (version.effectStatus() != VersionEffectStatus.EFFECTIVE || !version.isCurrent()) {
            throw new JobPermanentException("SAE-KB-2003", "版本当前状态不允许重建切片（仅生效中的当前版本）");
        }
        DocumentRow doc = documents.findById(version.documentId())
                .orElseThrow(() -> new JobPermanentException("SAE-JOB-4001", "标准题录不存在：" + version.documentId()));
        List<ClauseRow> clauseRows = clauses.listByVersion(versionId);
        int chunkCount = rebuildChunksFor(version, doc, clauseRows);
        String indexVersion = "kb-" + versionId + "-" + Instant.now().getEpochSecond();
        versions.updateIndex(versionId, indexVersion, chunkCount)
                .orElseThrow(() -> new JobPermanentException("SAE-KB-2003", "版本当前状态不允许重建切片（仅生效中的当前版本）"));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(versionId));
        detail.put("clauseCount", clauseRows.size());
        detail.put("chunkCount", chunkCount);
        detail.put("indexVersion", indexVersion);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_VERSION_REINDEXED,
                null, "system", "STANDARD_VERSION", String.valueOf(versionId),
                truncate("重建标准版本切片 " + doc.standardNo() + " " + version.versionLabel()
                        + "（" + chunkCount + " 个切片）", 255), detail));
        return new ReindexOutcome(clauseRows.size(), chunkCount, indexVersion);
    }

    // ================================================================== 批量标签

    /** 批量设置领域标签/行业：仅 DRAFT；domainTags 必填非空去重 trim（≤20 个、每项 ≤32 字）；返回命中条款数。 */
    @Transactional
    public ApplyTagsResult applyTags(long vid, ApplyTagsRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw new ApiException(ErrorCode.KB_2003, "当前版本状态不允许设置标签（仅草稿版本可设置）");
        }
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        List<String> tags = KbMappers.cleanTags(errors, "domainTags", request.domainTags(), true, "领域标签");
        String industryCode = null;
        if (request.industryCode() != null && !request.industryCode().isBlank()) {
            industryCode = request.industryCode().trim();
            if (industryCode.length() > 64) {
                errors.add(new FieldErrorItem("industryCode", request.industryCode(), "行业代码不能超过 64 字"));
            }
        }
        throwIfErrors(errors, "批量标签字段校验失败");
        boolean overwrite = Boolean.TRUE.equals(request.overwrite());
        int updated = clauses.applyTags(vid, tags, industryCode, overwrite, userId);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(vid));
        detail.put("domainTags", tags);
        detail.put("industryCode", industryCode);
        detail.put("overwrite", overwrite);
        detail.put("updated", updated);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_CLAUSE_TAGS_APPLIED,
                userId, actor.username(), "STANDARD_VERSION", String.valueOf(vid),
                truncate("批量设置条款标签：命中 " + updated + " 条（" + String.join("/", tags) + "）", 255), detail));
        return new ApplyTagsResult(updated);
    }

    // ================================================================== 内部辅助

    /** 供解析任务判断版本是否存在/是否草稿（只读）。 */
    @Transactional(readOnly = true)
    public Optional<VersionRow> findVersionRow(long versionId) {
        return versions.findById(versionId);
    }

    /** 读权限：ADMIN 直接通过；非 ADMIN 要求版本已发布过（published_at 非空），否则 404。 */
    void assertCanReadVersion(VersionRow version, CurrentUser actor) {
        if (!isAdmin(actor) && version.publishedAt() == null) {
            throw versionNotFound(version.id());
        }
    }

    DocumentRow requireDocument(long docId) {
        return documents.findById(docId).orElseThrow(() -> documentNotFound(docId));
    }

    VersionRow requireVersion(long vid) {
        return versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
    }

    VersionDto toVersionDto(VersionRow version) {
        return KbMappers.toVersionDto(version, clauses.countByVersion(version.id()));
    }

    DocumentDto toDocumentDto(DocumentRow doc) {
        CurrentVersionRow cv = versions.findCurrentByDocument(doc.id())
                .map(StandardAppService::toCurrentVersionRow)
                .orElse(null);
        int versionCount = versions.countByDocument(doc.id());
        return KbMappers.toDocumentDto(doc, cv, versionCount);
    }

    private static CurrentVersionRow toCurrentVersionRow(VersionRow v) {
        return new CurrentVersionRow(v.id(), v.versionLabel(), v.effectStatus(), v.isCurrent(), v.publishedAt(),
                v.publishedClauseCount(), v.effectiveDate());
    }

    /** 按 ChunkSplitter 规则重建某版本的切片（物理删旧插新），返回切片总数。 */
    private int rebuildChunksFor(VersionRow version, DocumentRow doc, List<ClauseRow> clauseRows) {
        chunks.deleteByVersion(version.id());
        int chunkCount = 0;
        for (ClauseRow clause : clauseRows) {
            List<ChunkDraft> drafts = ChunkSplitter.split(doc.standardNo(), version.versionLabel(), clause.clauseNo(),
                    clause.title(), clause.textContent(), clause.industryCode(), clause.domainTags());
            for (ChunkDraft draft : drafts) {
                chunks.insert(clause.id(), version.id(), draft.chunkNo(), draft, clause.clauseNo(),
                        VersionEffectStatus.EFFECTIVE.name(), clause.industryCode(), clause.domainTags());
                chunkCount++;
            }
        }
        return chunkCount;
    }

    private static CheckResult evaluate(DocumentRow doc, VersionRow version, List<ClauseRow> clauseRows) {
        List<ClauseView> views = clauseRows.stream()
                .map(c -> new ClauseView(c.id(), c.clauseNo(), c.textContent(), c.mandatory(), c.domainTags(),
                        c.anchors()))
                .toList();
        return PublishChecklist.evaluate(new DocumentMeta(doc.sourceType(), doc.standardNo()),
                new VersionMeta(version.reviewerName(), version.reviewerDate(), version.effectiveDate()), views);
    }

    /** 固化快照：document 关键字段 + version 字段 + clauses[] + publishedAt + clauseCount（不可变留存）。 */
    private static Map<String, Object> buildSnapshot(DocumentRow doc, VersionRow version, List<ClauseRow> clauseRows,
                                                    OffsetDateTime publishedAt, String note) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("documentId", String.valueOf(doc.id()));
        d.put("name", doc.name());
        d.put("standardNo", doc.standardNo());
        d.put("issuingBody", doc.issuingBody());
        d.put("publishDate", doc.publishDate() == null ? null : doc.publishDate().toString());
        d.put("effectiveDate", doc.effectiveDate() == null ? null : doc.effectiveDate().toString());
        d.put("standardLevel", doc.standardLevel());
        d.put("industryCode", doc.industryCode());
        d.put("scope", doc.scope());
        d.put("sourceUrl", doc.sourceUrl());
        d.put("sourceType", doc.sourceType().name());
        d.put("isCustomUnverified", doc.isCustomUnverified());
        snapshot.put("document", d);

        Map<String, Object> v = new LinkedHashMap<>();
        v.put("versionId", String.valueOf(version.id()));
        v.put("versionLabel", version.versionLabel());
        v.put("versionNo", version.versionNo());
        v.put("effectiveDate", version.effectiveDate() == null ? null : version.effectiveDate().toString());
        v.put("reviewerName", version.reviewerName());
        v.put("reviewerDate", version.reviewerDate() == null ? null : version.reviewerDate().toString());
        v.put("publishedNote", note == null ? "" : note);
        snapshot.put("version", v);

        List<Map<String, Object>> cl = new ArrayList<>();
        for (ClauseRow c : clauseRows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("clauseId", String.valueOf(c.id()));
            m.put("clauseNo", c.clauseNo());
            m.put("clausePath", c.clausePath());
            m.put("title", c.title());
            m.put("textContent", c.textContent());
            m.put("textHash", c.textHash());
            m.put("mandatory", c.mandatory().name());
            m.put("industryCode", c.industryCode());
            m.put("domainTags", c.domainTags());
            m.put("anchors", c.anchors());
            m.put("sortNo", c.sortNo());
            cl.add(m);
        }
        snapshot.put("clauses", cl);
        snapshot.put("publishedAt", publishedAt.toString());
        snapshot.put("clauseCount", clauseRows.size());
        return snapshot;
    }

    private Long resolveSupersedeTarget(long vid, DeactivateAction action, String supersededRaw) {
        if (action != DeactivateAction.SUPERSEDE) {
            // DEPRECATE 忽略传入的 supersededByVersionId
            return null;
        }
        if (supersededRaw == null || supersededRaw.isBlank()) {
            throw new ApiException(ErrorCode.KB_1004, "选择“被替代”时必须指定被替代的版本",
                    List.of(FieldErrorItem.of("supersededByVersionId", "被替代版本为必填")));
        }
        long targetId;
        try {
            targetId = Long.parseLong(supersededRaw.trim());
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.KB_1004, "supersededByVersionId 必须是数字字符串",
                    List.of(new FieldErrorItem("supersededByVersionId", supersededRaw, "必须是数字字符串")));
        }
        if (targetId == vid) {
            throw new ApiException(ErrorCode.KB_1004, "不能把版本标记为被自身替代",
                    List.of(new FieldErrorItem("supersededByVersionId", supersededRaw, "不能把版本标记为被自身替代")));
        }
        VersionRow target = versions.findById(targetId).orElse(null);
        if (target == null) {
            throw new ApiException(ErrorCode.KB_1004, "被替代版本不存在",
                    List.of(new FieldErrorItem("supersededByVersionId", supersededRaw, "被替代版本不存在")));
        }
        if (target.effectStatus() != VersionEffectStatus.EFFECTIVE || !target.isCurrent()) {
            throw new ApiException(ErrorCode.KB_1004, "被替代版本必须是生效中的当前版本",
                    List.of(new FieldErrorItem("supersededByVersionId", supersededRaw, "被替代版本必须是生效中的当前版本")));
        }
        return targetId;
    }

    private static DeactivateAction parseAction(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(ErrorCode.KB_1004, "停用动作 action 必填（DEPRECATE 或 SUPERSEDE）",
                    List.of(FieldErrorItem.of("action", "必须为 DEPRECATE 或 SUPERSEDE")));
        }
        try {
            return DeactivateAction.valueOf(raw.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.KB_1004, "停用动作 action 非法：" + raw,
                    List.of(new FieldErrorItem("action", raw, "必须为 DEPRECATE 或 SUPERSEDE")));
        }
    }

    private static String parseSourceTypeFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return SourceType.valueOf(raw.trim()).name();
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.KB_1004, "sourceType 只能是 OFFICIAL 或 CUSTOM",
                    List.of(new FieldErrorItem("sourceType", raw, "只能是 OFFICIAL 或 CUSTOM")));
        }
    }

    private static String parseEffectStatusFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return DocumentEffectStatus.valueOf(raw.trim()).name();
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.KB_1004,
                    "effectStatus 只能是 NOT_EFFECTIVE / EFFECTIVE / REPEALED / SUPERSEDED",
                    List.of(new FieldErrorItem("effectStatus", raw,
                            "只能是 NOT_EFFECTIVE / EFFECTIVE / REPEALED / SUPERSEDED")));
        }
    }

    private static SourceType parseSourceType(List<FieldErrorItem> errors, String raw) {
        if (raw == null || raw.isBlank()) {
            errors.add(new FieldErrorItem("sourceType", raw, "来源类型必填（OFFICIAL 或 CUSTOM）"));
            return null;
        }
        try {
            return SourceType.valueOf(raw.trim());
        } catch (IllegalArgumentException ex) {
            errors.add(new FieldErrorItem("sourceType", raw, "来源类型只能是 OFFICIAL 或 CUSTOM"));
            return null;
        }
    }

    private static void throwIfErrors(List<FieldErrorItem> errors, String detail) {
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.KB_1004, detail, errors);
        }
    }

    private static ApiException duplicateStandardNo(String standardNo) {
        return new ApiException(ErrorCode.KB_1002, "标准编号已存在：" + standardNo,
                List.of(new FieldErrorItem("standardNo", standardNo, "标准编号已存在")));
    }

    private static ApiException duplicateVersionLabel(String versionLabel) {
        return new ApiException(ErrorCode.KB_1002, "版本标识已存在：" + versionLabel,
                List.of(new FieldErrorItem("versionLabel", versionLabel, "版本标识已存在")));
    }

    private static ApiException documentNotFound(long docId) {
        return new ApiException(ErrorCode.KB_2001, "标准文档不存在或无权访问：" + docId);
    }

    private static ApiException versionNotFound(long vid) {
        return new ApiException(ErrorCode.KB_2001, "标准版本不存在或无权访问：" + vid);
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static Long parseUserId(CurrentUser actor) {
        if (actor == null || actor.userId() == null) {
            throw new IllegalStateException("缺少当前登录用户");
        }
        try {
            return Long.valueOf(actor.userId());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static void addIfChanged(Map<String, Object> diff, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("before", before);
            change.put("after", after);
            diff.put(field, change);
        }
    }

    private static String truncate(String value, int maxLen) {
        return KbMappers.truncate(value, maxLen);
    }
}
