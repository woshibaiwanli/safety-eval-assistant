package com.sae.kb.app;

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
import com.sae.kb.api.dto.ClauseDto;
import com.sae.kb.api.dto.CreateClauseRequest;
import com.sae.kb.api.dto.MergeClauseRequest;
import com.sae.kb.api.dto.SplitClauseRequest;
import com.sae.kb.api.dto.SplitResultDto;
import com.sae.kb.api.dto.UpdateClauseRequest;
import com.sae.kb.domain.Anchor;
import com.sae.kb.domain.ClauseStatus;
import com.sae.kb.domain.Mandatory;
import com.sae.kb.domain.TextHashing;
import com.sae.kb.domain.VersionEffectStatus;
import com.sae.kb.infra.KbClauseRepository;
import com.sae.kb.infra.KbClauseRepository.ClauseRow;
import com.sae.kb.infra.StandardDocumentRepository;
import com.sae.kb.infra.StandardDocumentRepository.DocumentRow;
import com.sae.kb.infra.StandardVersionRepository;
import com.sae.kb.infra.StandardVersionRepository.VersionRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 条款校对用例服务：列表/查看、新增、编辑、删除、拆分、合并（及排序重排）。
 *
 * <p>所有写操作仅对草稿版本开放（版本不存在 → KB_2001；非 DRAFT → KB_2003）；带 If-Match 的操作乐观锁冲突 →
 * 409 KB_2005 + currentVersion；每个写操作后统一 {@code renumber} 把版本内 sort_no 重排为 1..n。</p>
 */
@Service
public class ClauseAppService {

    private final KbClauseRepository clauses;
    private final StandardVersionRepository versions;
    private final StandardDocumentRepository documents;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUserProvider;

    public ClauseAppService(KbClauseRepository clauses, StandardVersionRepository versions,
                            StandardDocumentRepository documents, AuditRecorder audit,
                            CurrentUserProvider currentUserProvider) {
        this.clauses = clauses;
        this.versions = versions;
        this.documents = documents;
        this.audit = audit;
        this.currentUserProvider = currentUserProvider;
    }

    /** 条款列表：按 (sort_no, id) 排序；非 ADMIN 仅能看已发布版本（否则 404 KB_2001）。 */
    @Transactional(readOnly = true)
    public PageResponse<ClauseDto> list(long vid, String keyword, Integer page, Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (!isAdmin(actor) && version.publishedAt() == null) {
            throw versionNotFound(vid);
        }
        PageQuery query = PageQuery.of(page, pageSize);
        long total = clauses.count(vid, keyword);
        if (total == 0) {
            return PageResponse.of(List.of(), query, 0);
        }
        List<ClauseDto> items = clauses.search(vid, keyword, query.pageSize(), query.offset()).stream()
                .map(KbMappers::toClauseDto)
                .toList();
        return PageResponse.of(items, query, total);
    }

    /** 新增条款（追加到版本末尾，sort_no = max+1 后统一 renumber）；条款号重复 → KB_1004 fieldError clauseNo。 */
    @Transactional
    public ClauseDto create(long vid, CreateClauseRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        VersionRow version = requireDraftVersion(vid);
        DocumentRow doc = documents.findById(version.documentId())
                .orElseThrow(() -> new ApiException(ErrorCode.KB_2001, "标准文档不存在或无权访问：" + version.documentId()));
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        String clauseNo = KbMappers.checkText(errors, "clauseNo", request.clauseNo(), 64, true, "条款号");
        String textContent = request.textContent() == null ? null : request.textContent().strip();
        if (textContent == null || textContent.isEmpty()) {
            errors.add(new FieldErrorItem("textContent", request.textContent(), "条款正文不能为空"));
        } else if (textContent.length() > 20000) {
            errors.add(new FieldErrorItem("textContent", null, "条款正文不能超过 20000 字"));
        }
        String clausePath = request.clausePath() == null || request.clausePath().isBlank()
                ? clauseNo : KbMappers.checkText(errors, "clausePath", request.clausePath(), 256, false, "条款路径");
        String title = request.title() == null ? "" : KbMappers.checkText(errors, "title", request.title(), 255, false, "条款标题");
        int clauseLevel = request.clauseLevel() == null ? 1 : request.clauseLevel();
        if (clauseLevel < 1 || clauseLevel > 3) {
            errors.add(new FieldErrorItem("clauseLevel", request.clauseLevel(), "条款层级只能是 1–3"));
        }
        Mandatory mandatory = parseMandatory(errors, request.mandatory(), Mandatory.UNSPECIFIED);
        List<String> domainTags = KbMappers.cleanTags(errors, "domainTags", request.domainTags(), false, "领域标签");
        List<Anchor> anchors = KbMappers.toAnchors(errors, request.anchors(), clauseNo);
        String industryCode;
        if (request.industryCode() == null || request.industryCode().isBlank()) {
            industryCode = doc.industryCode() == null ? "" : doc.industryCode();
        } else {
            industryCode = KbMappers.checkText(errors, "industryCode", request.industryCode(), 64, false, "行业代码");
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.KB_1004, "条款字段校验失败", errors);
        }
        if (clauses.existsClauseNo(vid, clauseNo, null)) {
            throw duplicateClauseNo("clauseNo", clauseNo);
        }
        String hash = TextHashing.sha256Hex(textContent);
        int sortNo = clauses.maxSortNo(vid) + 1;
        ClauseRow created;
        try {
            created = clauses.insert(vid, doc.id(), clauseNo, clausePath == null || clausePath.isBlank() ? clauseNo : clausePath,
                    title == null ? "" : title, textContent, hash, clauseLevel, mandatory,
                    industryCode == null ? "" : industryCode, domainTags, anchors, ClauseStatus.DRAFT, null, sortNo, userId);
        } catch (DuplicateKeyException ex) {
            throw duplicateClauseNo("clauseNo", clauseNo);
        }
        clauses.renumber(vid);
        ClauseRow fresh = clauses.findById(created.id()).orElse(created);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(vid));
        detail.put("clauseId", String.valueOf(fresh.id()));
        detail.put("clauseNo", fresh.clauseNo());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_CLAUSE_CREATED,
                userId, actor.username(), "KB_CLAUSE", String.valueOf(fresh.id()),
                truncate("新增条款 " + fresh.clauseNo() + "（" + doc.standardNo() + "）", 255), detail));
        return KbMappers.toClauseDto(fresh);
    }

    /** 编辑条款（部分字段 null=不改）：仅草稿版本；改正文重算 textHash；改条款号需版本内唯一。 */
    @Transactional
    public ClauseDto update(long clauseId, int expectedVersion, UpdateClauseRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        ClauseRow current = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
        requireDraftVersion(current.standardVersionId());
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        String clauseNo = request.clauseNo() == null ? current.clauseNo()
                : KbMappers.checkText(errors, "clauseNo", request.clauseNo(), 64, true, "条款号");
        String clausePath;
        if (request.clausePath() != null) {
            clausePath = KbMappers.checkText(errors, "clausePath", request.clausePath(), 256, false, "条款路径");
        } else {
            clausePath = clauseNo.equals(current.clauseNo()) ? current.clausePath() : clauseNo;
        }
        if (clausePath == null || clausePath.isBlank()) {
            clausePath = clauseNo;
        }
        String textContent;
        if (request.textContent() == null) {
            textContent = current.textContent();
        } else {
            textContent = request.textContent().strip();
            if (textContent.isEmpty()) {
                errors.add(new FieldErrorItem("textContent", request.textContent(), "条款正文不能为空"));
            } else if (textContent.length() > 20000) {
                errors.add(new FieldErrorItem("textContent", null, "条款正文不能超过 20000 字"));
            }
        }
        String title = request.title() == null ? current.title()
                : KbMappers.checkText(errors, "title", request.title(), 255, false, "条款标题");
        int clauseLevel = request.clauseLevel() == null ? current.clauseLevel() : request.clauseLevel();
        if (clauseLevel < 1 || clauseLevel > 3) {
            errors.add(new FieldErrorItem("clauseLevel", request.clauseLevel(), "条款层级只能是 1–3"));
        }
        Mandatory mandatory = request.mandatory() == null || request.mandatory().isBlank()
                ? current.mandatory() : parseMandatory(errors, request.mandatory(), current.mandatory());
        String industryCode = request.industryCode() == null ? current.industryCode()
                : KbMappers.checkText(errors, "industryCode", request.industryCode(), 64, false, "行业代码");
        List<String> domainTags = request.domainTags() == null ? current.domainTags()
                : KbMappers.cleanTags(errors, "domainTags", request.domainTags(), false, "领域标签");
        List<Anchor> anchors = request.anchors() == null ? current.anchors()
                : KbMappers.toAnchors(errors, request.anchors(), clauseNo);
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.KB_1004, "条款字段校验失败", errors);
        }
        if (!clauseNo.equals(current.clauseNo()) && clauses.existsClauseNo(current.standardVersionId(), clauseNo, clauseId)) {
            throw duplicateClauseNo("clauseNo", clauseNo);
        }
        String hash = TextHashing.sha256Hex(textContent);
        Optional<ClauseRow> updated = clauses.update(clauseId, expectedVersion, clauseNo, clausePath,
                title == null ? "" : title, textContent, hash, clauseLevel, mandatory,
                industryCode == null ? "" : industryCode, domainTags, anchors, userId);
        if (updated.isEmpty()) {
            ClauseRow latest = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
            requireDraftVersion(latest.standardVersionId());
            throw ApiException.conflict(ErrorCode.KB_2005, "条款已被他人修改，请刷新后重试", latest.version());
        }
        ClauseRow saved = updated.get();
        Map<String, Object> diff = new LinkedHashMap<>();
        addIfChanged(diff, "clauseNo", current.clauseNo(), saved.clauseNo());
        addIfChanged(diff, "clausePath", current.clausePath(), saved.clausePath());
        addIfChanged(diff, "title", current.title(), saved.title());
        addIfChanged(diff, "textContent", current.textHash(), saved.textHash());
        addIfChanged(diff, "clauseLevel", current.clauseLevel(), saved.clauseLevel());
        addIfChanged(diff, "mandatory", current.mandatory().name(), saved.mandatory().name());
        addIfChanged(diff, "industryCode", current.industryCode(), saved.industryCode());
        addIfChanged(diff, "domainTags", current.domainTags(), saved.domainTags());
        addIfChanged(diff, "anchors", current.anchors().size(), saved.anchors().size());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(current.standardVersionId()));
        detail.put("clauseNo", saved.clauseNo());
        detail.put("changes", diff.keySet());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_CLAUSE_UPDATED,
                userId, actor.username(), "KB_CLAUSE", String.valueOf(clauseId),
                truncate("修改条款 " + saved.clauseNo() + "：" + (diff.isEmpty() ? "无字段变化" : String.join("/", diff.keySet())), 255),
                detail));
        return KbMappers.toClauseDto(saved);
    }

    /** 软删条款（仅草稿版本；If-Match 冲突 → KB_2005）；删除后统一 renumber。 */
    @Transactional
    public void delete(long clauseId, int expectedVersion) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        ClauseRow current = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
        VersionRow version = versions.findById(current.standardVersionId()).orElseThrow(() -> versionNotFound(current.standardVersionId()));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw notDraft();
        }
        Optional<Long> deleted = clauses.softDelete(clauseId, expectedVersion, userId);
        if (deleted.isEmpty()) {
            ClauseRow latest = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
            VersionRow latestVersion = versions.findById(latest.standardVersionId()).orElseThrow(() -> versionNotFound(latest.standardVersionId()));
            if (latestVersion.effectStatus() != VersionEffectStatus.DRAFT) {
                throw notDraft();
            }
            throw ApiException.conflict(ErrorCode.KB_2005, "条款已被他人修改，请刷新后重试", latest.version());
        }
        clauses.renumber(current.standardVersionId());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(current.standardVersionId()));
        detail.put("clauseId", String.valueOf(clauseId));
        detail.put("clauseNo", current.clauseNo());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_CLAUSE_DELETED,
                userId, actor.username(), "KB_CLAUSE", String.valueOf(clauseId),
                truncate("删除条款 " + current.clauseNo(), 255), detail));
    }

    /**
     * 拆分条款：a 保留前半（trim），新条款 b 取后半（trim）插到 a 之后；b 复制 a 的 domainTags/强制属性/层级/行业，
     * b.anchors 为空、prev_clause_id 不设；两侧正文 trim 后不能为空（否则 KB_1004 "拆分点过于靠边"）。
     */
    @Transactional
    public SplitResultDto split(long clauseId, int expectedVersion, SplitClauseRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        ClauseRow a = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
        requireDraftVersion(a.standardVersionId());
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        String text = a.textContent() == null ? "" : a.textContent();
        List<FieldErrorItem> errors = new ArrayList<>();
        Integer splitAt = request.splitAt();
        if (splitAt == null) {
            errors.add(FieldErrorItem.of("splitAt", "拆分位置必填"));
        } else if (text.length() < 2 || splitAt < 1 || splitAt > text.length() - 1) {
            errors.add(new FieldErrorItem("splitAt", splitAt, "拆分位置必须在 1 到 " + Math.max(1, text.length() - 1) + " 之间"));
        }
        String newClauseNo = KbMappers.checkText(errors, "newClauseNo", request.newClauseNo(), 64, true, "新条款号");
        if (newClauseNo != null && !newClauseNo.isEmpty() && newClauseNo.equals(a.clauseNo())) {
            errors.add(new FieldErrorItem("newClauseNo", newClauseNo, "新条款号不能与原条款号相同"));
        }
        String newTitle = request.newTitle() == null ? ""
                : KbMappers.checkText(errors, "newTitle", request.newTitle(), 255, false, "新条款标题");
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.KB_1004, "条款拆分字段校验失败", errors);
        }
        String firstText = text.substring(0, splitAt).trim();
        String secondText = text.substring(splitAt).trim();
        if (firstText.isEmpty() || secondText.isEmpty()) {
            throw new ApiException(ErrorCode.KB_1004, "拆分点过于靠边（拆分后的条款正文不能为空）",
                    List.of(new FieldErrorItem("splitAt", splitAt, "拆分点过于靠边（拆分后的条款正文不能为空）")));
        }
        if (clauses.existsClauseNo(a.standardVersionId(), newClauseNo, null)) {
            throw duplicateClauseNo("newClauseNo", newClauseNo);
        }
        Optional<ClauseRow> updatedA = clauses.update(clauseId, expectedVersion, a.clauseNo(), a.clausePath(),
                a.title(), firstText, TextHashing.sha256Hex(firstText), a.clauseLevel(), a.mandatory(),
                a.industryCode(), a.domainTags(), a.anchors(), userId);
        if (updatedA.isEmpty()) {
            ClauseRow latest = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
            requireDraftVersion(latest.standardVersionId());
            throw ApiException.conflict(ErrorCode.KB_2005, "条款已被他人修改，请刷新后重试", latest.version());
        }
        int aSortNo = a.sortNo();
        clauses.shiftSortNoAfter(a.standardVersionId(), aSortNo);
        ClauseRow b;
        try {
            b = clauses.insert(a.standardVersionId(), a.documentId(), newClauseNo, newClauseNo,
                    newTitle == null ? "" : newTitle, secondText, TextHashing.sha256Hex(secondText), a.clauseLevel(),
                    a.mandatory(), a.industryCode(), a.domainTags(), List.of(), ClauseStatus.DRAFT, null,
                    aSortNo + 1, userId);
        } catch (DuplicateKeyException ex) {
            throw duplicateClauseNo("newClauseNo", newClauseNo);
        }
        clauses.renumber(a.standardVersionId());
        ClauseRow freshA = clauses.findById(clauseId).orElse(updatedA.get());
        ClauseRow freshB = clauses.findById(b.id()).orElse(b);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(a.standardVersionId()));
        detail.put("clauseId", String.valueOf(clauseId));
        detail.put("newClauseId", String.valueOf(freshB.id()));
        detail.put("splitAt", splitAt);
        detail.put("newClauseNo", newClauseNo);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_CLAUSE_SPLIT,
                userId, actor.username(), "KB_CLAUSE", String.valueOf(clauseId),
                truncate("拆分条款 " + a.clauseNo() + " → 新增 " + newClauseNo, 255), detail));
        return new SplitResultDto(KbMappers.toClauseDto(freshA), KbMappers.toClauseDto(freshB));
    }

    /**
     * 合并到下一条：a = 路径条款，b = nextClauseId（必须同版本且 b.sortNo == a.sortNo + 1）；
     * 正文 = a + separator（缺省 "\n"） + b；mandatory 取更强、anchors 相连、domainTags 去重并集；b 软删后 renumber。
     */
    @Transactional
    public ClauseDto merge(long clauseId, int expectedVersion, MergeClauseRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long userId = parseUserId(actor);
        ClauseRow a = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
        requireDraftVersion(a.standardVersionId());
        if (request == null) {
            throw new ApiException(ErrorCode.KB_1004, "请求体不能为空");
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        if (request.nextClauseId() == null || request.nextClauseId().isBlank()) {
            errors.add(FieldErrorItem.of("nextClauseId", "nextClauseId 必填（下一条条款 id）"));
        }
        Long nextId = KbMappers.parseLong(errors, "nextClauseId", request.nextClauseId(), "下一条条款 id");
        String separator = request.separator() == null ? "\n" : request.separator();
        if (separator.length() > 10) {
            errors.add(new FieldErrorItem("separator", separator, "合并分隔符不能超过 10 个字符"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.KB_1004, "条款合并字段校验失败", errors);
        }
        if (nextId.equals(clauseId)) {
            throw new ApiException(ErrorCode.KB_1004, "只能合并相邻的下一条条款",
                    List.of(new FieldErrorItem("nextClauseId", request.nextClauseId(), "不能与自身合并")));
        }
        ClauseRow b = clauses.findById(nextId).orElse(null);
        if (b == null || b.standardVersionId() != a.standardVersionId() || b.sortNo() != a.sortNo() + 1) {
            throw new ApiException(ErrorCode.KB_1004, "只能合并相邻的下一条条款",
                    List.of(new FieldErrorItem("nextClauseId", request.nextClauseId(), "只能合并相邻的下一条条款")));
        }
        String mergedText = a.textContent() + separator + b.textContent();
        Mandatory mergedMandatory = Mandatory.stronger(a.mandatory(), b.mandatory());
        List<Anchor> mergedAnchors = new ArrayList<>(a.anchors());
        mergedAnchors.addAll(b.anchors());
        LinkedHashSet<String> mergedTagSet = new LinkedHashSet<>(a.domainTags());
        mergedTagSet.addAll(b.domainTags());
        List<String> mergedTags = List.copyOf(mergedTagSet);
        Optional<ClauseRow> updated = clauses.update(clauseId, expectedVersion, a.clauseNo(), a.clausePath(),
                a.title(), mergedText, TextHashing.sha256Hex(mergedText), a.clauseLevel(), mergedMandatory,
                a.industryCode(), mergedTags, mergedAnchors, userId);
        if (updated.isEmpty()) {
            ClauseRow latest = clauses.findById(clauseId).orElseThrow(() -> clauseNotFound(clauseId));
            requireDraftVersion(latest.standardVersionId());
            throw ApiException.conflict(ErrorCode.KB_2005, "条款已被他人修改，请刷新后重试", latest.version());
        }
        clauses.softDeleteById(nextId, userId);
        clauses.renumber(a.standardVersionId());
        ClauseRow fresh = clauses.findById(clauseId).orElse(updated.get());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("versionId", String.valueOf(a.standardVersionId()));
        detail.put("clauseId", String.valueOf(clauseId));
        detail.put("mergedClauseId", String.valueOf(nextId));
        detail.put("clauseNo", a.clauseNo());
        detail.put("mergedClauseNo", b.clauseNo());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.KB_CLAUSE_MERGED,
                userId, actor.username(), "KB_CLAUSE", String.valueOf(clauseId),
                truncate("合并条款 " + b.clauseNo() + " → " + a.clauseNo(), 255), detail));
        return KbMappers.toClauseDto(fresh);
    }

    // ------------------------------------------------------------------ 内部辅助

    /** 写条款类操作前置校验：版本不存在/已删 → KB_2001；非 DRAFT → KB_2003。 */
    private VersionRow requireDraftVersion(long vid) {
        VersionRow version = versions.findById(vid).orElseThrow(() -> versionNotFound(vid));
        if (version.effectStatus() != VersionEffectStatus.DRAFT) {
            throw notDraft();
        }
        return version;
    }

    private static ApiException notDraft() {
        return new ApiException(ErrorCode.KB_2003, "当前版本状态不允许修改条款（仅草稿版本可编辑条款）");
    }

    private static Mandatory parseMandatory(List<FieldErrorItem> errors, String raw, Mandatory fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Mandatory.valueOf(raw.trim());
        } catch (IllegalArgumentException ex) {
            errors.add(new FieldErrorItem("mandatory", raw, "只能是 MANDATORY / RECOMMENDED / UNSPECIFIED"));
            return fallback;
        }
    }

    private static ApiException duplicateClauseNo(String field, String clauseNo) {
        return new ApiException(ErrorCode.KB_1004, "条款号已存在：" + clauseNo,
                List.of(new FieldErrorItem(field, clauseNo, "条款号已存在")));
    }

    private static ApiException clauseNotFound(long clauseId) {
        return new ApiException(ErrorCode.KB_2001, "条款不存在或无权访问：" + clauseId);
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
