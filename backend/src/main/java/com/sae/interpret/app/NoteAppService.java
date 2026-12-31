package com.sae.interpret.app;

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
import com.sae.interpret.api.dto.NoteCreateRequest;
import com.sae.interpret.api.dto.NoteCreatedDto;
import com.sae.interpret.api.dto.NoteDto;
import com.sae.interpret.infra.InterpretNoteRepository;
import com.sae.interpret.infra.InterpretNoteRepository.NoteRow;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.kb.api.KbRetrievalPort.InterpretableClause;
import com.sae.project.api.ProfileReadPort;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 解读笔记（m4-spec §4）：保存用户显式“保存为笔记”的解读内容与查询。
 *
 * <ul>
 *   <li>create：clauseId 必须存在（404 SAE-INT-2001）、projectId 非空必须存在；content 去空白后 1..5000（400 INT-1001）；
 *       generic/promptVersion 允许显式传（缺省 false / f2-interpret@v1）；standard_version_id/profile_id/profile_version
 *       由服务端从条款与档案取；写审计 INTERPRET_NOTE_CREATED；返回 {noteId, createdAt(+08:00)}；</li>
 *   <li>list：projectId/clauseId 可选过滤；mine=true 只看自己；分页 PageResponse；</li>
 *   <li>get：不存在 → 404 SAE-INT-2001。</li>
 * </ul>
 *
 * <p>事务：写库单条 INSERT 自动提交，**不加 @Transactional**。</p>
 */
@Service
public class NoteAppService {

    static final String DEFAULT_PROMPT_VERSION = "f2-interpret@v1";
    /** prompt_version 列宽（VARCHAR(64)）。 */
    private static final int PROMPT_VERSION_MAX = 64;
    /** content 去空白后长度上限。 */
    private static final int CONTENT_MAX = 5000;

    private final KbRetrievalPort kbPort;
    private final ProfileReadPort profilePort;
    private final InterpretNoteRepository noteRepository;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder audit;

    public NoteAppService(KbRetrievalPort kbPort, ProfileReadPort profilePort,
                          InterpretNoteRepository noteRepository, CurrentUserProvider currentUserProvider,
                          AuditRecorder audit) {
        this.kbPort = kbPort;
        this.profilePort = profilePort;
        this.noteRepository = noteRepository;
        this.currentUserProvider = currentUserProvider;
        this.audit = audit;
    }

    /** POST /api/interpret/notes：保存笔记并写审计。 */
    public NoteCreatedDto create(NoteCreateRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());
        NoteCreateRequest req = request == null
                ? new NoteCreateRequest(null, null, null, null, null, null) : request;

        List<FieldErrorItem> errors = new ArrayList<>();
        String clauseIdRaw = trimmed(req.clauseId());
        Long clauseId = InterpretAppService.parseLongStrict(clauseIdRaw);
        if (clauseIdRaw.isEmpty() || clauseId == null || clauseId <= 0) {
            errors.add(new FieldErrorItem("clauseId", req.clauseId(), "clauseId 必须为数字字符串"));
        }
        String content = req.content() == null ? "" : req.content().trim();
        if (content.isEmpty()) {
            errors.add(new FieldErrorItem("content", req.content(), "content 不能为空"));
        } else if (content.length() > CONTENT_MAX) {
            errors.add(new FieldErrorItem("content", req.content(),
                    "content 去空白后长度不能超过 " + CONTENT_MAX + " 个字符"));
        }
        Long projectId = null;
        String projectIdRaw = trimmed(req.projectId());
        if (!projectIdRaw.isEmpty()) {
            projectId = InterpretAppService.parseLongStrict(projectIdRaw);
            if (projectId == null || projectId <= 0) {
                errors.add(new FieldErrorItem("projectId", req.projectId(), "projectId 必须为数字字符串"));
                projectId = null;
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.INT_1001, "笔记入参校验失败", errors);
        }

        // 条款必须存在；项目必须存在
        if (!kbPort.clauseExists(clauseId)) {
            throw new ApiException(ErrorCode.INT_2001, "条款不存在：" + clauseIdRaw);
        }
        if (projectId != null) {
            profilePort.findByProjectId(projectId)
                    .orElseThrow(() -> new ApiException(ErrorCode.INT_2001, "项目不存在：" + projectIdRaw));
        }

        // 服务端补齐上下文字段：条款版本、档案 id/版本、generic、promptVersion
        Long standardVersionId = null;
        InterpretableClause clause = kbPort.clauseForInterpret(clauseId);
        if (clause != null) {
            standardVersionId = clause.standardVersionId();
        }
        Long profileId = null;
        Integer profileVersion = null;
        if (projectId != null) {
            var snapshot = profilePort.findByProjectId(projectId).orElse(null);
            if (snapshot != null) {
                profileId = snapshot.profileId();
                profileVersion = snapshot.profileVersion();
            }
        }
        boolean generic = Boolean.TRUE.equals(req.generic());
        String promptVersion = trimmed(req.promptVersion());
        if (promptVersion.isEmpty()) {
            promptVersion = DEFAULT_PROMPT_VERSION;
        }
        promptVersion = promptVersion.length() > PROMPT_VERSION_MAX
                ? promptVersion.substring(0, PROMPT_VERSION_MAX) : promptVersion;

        long noteId = noteRepository.insert(projectId, clauseId, standardVersionId, profileId, profileVersion,
                promptVersion, generic, content, userId);
        NoteRow row = noteRepository.findById(noteId)
                .orElseThrow(() -> new IllegalStateException("笔记写入后读取失败：" + noteId));

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("noteId", String.valueOf(noteId));
        detail.put("clauseId", String.valueOf(clauseId));
        detail.put("projectId", projectId == null ? null : String.valueOf(projectId));
        detail.put("generic", generic);
        detail.put("promptVersion", promptVersion);
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.INTERPRET_NOTE_CREATED, userId,
                actor.username(), "INTERPRET_NOTE", String.valueOf(noteId), "保存条款解读笔记", detail));
        return new NoteCreatedDto(String.valueOf(noteId), row.createdAt());
    }

    /** GET /api/interpret/notes：分页查询（projectId/clauseId 可选过滤；mine=true 只看自己）。 */
    public PageResponse<NoteDto> list(String projectIdRaw, String clauseIdRaw, Boolean mine,
                                      Integer page, Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = Long.parseLong(actor.userId());

        Long projectId = parseFilter("projectId", projectIdRaw);
        Long clauseId = parseFilter("clauseId", clauseIdRaw);
        Long createdBy = Boolean.TRUE.equals(mine) ? userId : null;

        PageQuery query = PageQuery.of(page, pageSize);
        long total = noteRepository.count(projectId, clauseId, createdBy);
        List<NoteDto> items = total == 0 ? List.of()
                : noteRepository.search(projectId, clauseId, createdBy, query.pageSize(), query.offset()).stream()
                        .map(NoteAppService::toDto).toList();
        return PageResponse.of(items, query, total);
    }

    /** GET /api/interpret/notes/{noteId}：不存在（含非数字 id）→ 404 SAE-INT-2001。 */
    public NoteDto get(String noteIdRaw) {
        Long noteId = InterpretAppService.parseLongStrict(noteIdRaw);
        if (noteId == null || noteId <= 0) {
            throw new ApiException(ErrorCode.INT_2001, "笔记不存在：" + noteIdRaw);
        }
        NoteRow row = noteRepository.findById(noteId)
                .orElseThrow(() -> new ApiException(ErrorCode.INT_2001, "笔记不存在：" + noteIdRaw));
        return toDto(row);
    }

    // ------------------------------------------------------------------ 内部工具

    private static Long parseFilter(String field, String raw) {
        String value = trimmed(raw);
        if (value.isEmpty()) {
            return null;
        }
        Long parsed = InterpretAppService.parseLongStrict(value);
        if (parsed == null || parsed <= 0) {
            throw new ApiException(ErrorCode.INT_1001, "过滤参数非法",
                    List.of(new FieldErrorItem(field, raw, field + " 必须为数字字符串")));
        }
        return parsed;
    }

    private static NoteDto toDto(NoteRow row) {
        return new NoteDto(
                String.valueOf(row.id()),
                row.projectId() == null ? null : String.valueOf(row.projectId()),
                String.valueOf(row.clauseId()),
                row.standardVersionId() == null ? null : String.valueOf(row.standardVersionId()),
                row.profileId() == null ? null : String.valueOf(row.profileId()),
                row.generic(),
                row.promptVersion(),
                row.content(),
                String.valueOf(row.createdBy()),
                row.createdAt());
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }
}
