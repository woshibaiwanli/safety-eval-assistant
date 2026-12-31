package com.sae.remediation.app;

import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.F4Measure;
import com.sae.ai.api.F4RemediateCommand;
import com.sae.ai.api.F4RemediateResult;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.issue.api.IssueReadPort;
import com.sae.issue.api.IssueReadPort.IssueFacts;
import com.sae.project.api.ProfileReadPort;
import com.sae.project.api.ProfileReadPort.ProfileSnapshot;
import com.sae.remediation.api.dto.IssueSummaryDto;
import com.sae.remediation.api.dto.MeasureDto;
import com.sae.remediation.api.dto.RemediationCreateRequest;
import com.sae.remediation.api.dto.RemediationDto;
import com.sae.remediation.api.dto.RemediationUpdateRequest;
import com.sae.remediation.api.dto.RemediationVersionDto;

import com.sae.remediation.app.RemediationDocxWriter.DocxData;
import com.sae.remediation.app.RemediationDocxWriter.Measure;
import com.sae.remediation.app.RemediationDocxWriter.SummaryRow;
import com.sae.remediation.infra.RemediationRepository;
import com.sae.remediation.infra.RemediationRepository.RemediationRow;
import com.sae.remediation.infra.RemediationRepository.VersionRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * F4-1 单条整改编排（m5-spec §B4）：
 *
 * <ol>
 *   <li>POST /api/remediations：读 {@link IssueReadPort#issueFacts}（null/越权 → 404 SAE-REM-2001）；
 *       mode 缺省 = state==CONFIRMED ? LIVE : DRAFT_REFERENCE；已有未删除方案 → 409 SAE-REM-2002；
 *       调 {@link AiGateway#remediateF4}（失败不抛，succeeded=false → 按映射透传 SAE-AI-4001..4005）；
 *       成功：快照问题单 + 写 remediation / remediation_version v1 / 审计 REMEDIATION_GENERATED；</li>
 *   <li>GET 列表/详情：非 ADMIN 强制 mine；详情含版本历史；</li>
 *   <li>PATCH：If-Match 必带；三组措施整体替换 → 新 remediation_version（version+1）+ 审计 REMEDIATION_UPDATED；</li>
 *   <li>POST /{id}/export：issue 已 VOIDED → 409 SAE-REM-2003；否则 {@link RemediationDocxWriter} 生成 docx、
 *       记录 exported_at/exported_version + 审计 REMEDIATION_EXPORTED。</li>
 * </ol>
 *
 * <p>事务边界：AI 调用不进事务（同 InterpretAppService 口径——外部调用不应持有数据库连接）；
 * 多表写（remediation + remediation_version + 审计）用 {@link TransactionTemplate} 包在一个事务里。</p>
 */
@Service
public class RemediationAppService {

    private static final Logger log = LoggerFactory.getLogger(RemediationAppService.class);

    static final String MODE_LIVE = "LIVE";
    static final String MODE_DRAFT_REFERENCE = "DRAFT_REFERENCE";
    private static final Set<String> MODES = Set.of(MODE_LIVE, MODE_DRAFT_REFERENCE);

    private static final Set<String> SOURCE_LABELS = Set.of("BASED_ON_FACT", "AI_SUGGESTION");
    private static final String DEFAULT_SOURCE_LABEL = "BASED_ON_FACT";

    /** profileSummary 截断长度（与 F2 解读口径一致）。 */
    private static final int PROFILE_SUMMARY_MAX = 500;
    /** 措施文本字段截断长度。 */
    private static final int TEXT_MAX = 200;
    private static final int SHORT_TEXT_MAX = 100;
    private static final int CHANGE_NOTE_MAX = 500;
    /** 每组措施条数上限。 */
    private static final int MEASURES_MAX = 20;

    /** AI 降级原因 → 错误码与中文文案（透传 SAE-AI-4001..4005）。 */
    private static final Map<AiDegradeReason, ErrorCode> DEGRADE_CODES = Map.of(
            AiDegradeReason.AI_TIMEOUT, ErrorCode.AI_4001,
            AiDegradeReason.AI_RATE_LIMITED, ErrorCode.AI_4002,
            AiDegradeReason.AI_OUTPUT_INVALID, ErrorCode.AI_4003,
            AiDegradeReason.AI_BUDGET_EXCEEDED, ErrorCode.AI_4004,
            AiDegradeReason.AI_NOT_CONFIGURED, ErrorCode.AI_4005);
    private static final Map<AiDegradeReason, String> DEGRADE_MESSAGES = Map.of(
            AiDegradeReason.AI_TIMEOUT, "AI 生成整改方案超时，请稍后重试或人工填写措施",
            AiDegradeReason.AI_RATE_LIMITED, "AI 请求过于频繁，请稍后重试或人工填写措施",
            AiDegradeReason.AI_OUTPUT_INVALID, "AI 返回的整改方案不合法，请重试或人工填写措施",
            AiDegradeReason.AI_BUDGET_EXCEEDED, "今日 AI 调用额度已用完，请明日再试或人工填写措施",
            AiDegradeReason.AI_NOT_CONFIGURED, "未配置真实模型，无法生成整改方案，请人工填写措施");

    private final AiGateway aiGateway;
    /**
     * 问题单只读端口（惰性解析）。
     *
     * <p>过渡说明：M5 第二批 issue 模块并行开发中，{@code IssueReadPortImpl} 尚未提供；
     * 用 {@link ObjectProvider} 使应用在本工作树（无实现 Bean）也能正常启动——调用时才解析，
     * 缺实现则 503 提示；backend-issue 合入后自动切到真实实现，无需改代码。</p>
     */
    private final ObjectProvider<IssueReadPort> issueReadPortProvider;
    private final ProfileReadPort profilePort;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUserProvider;
    private final ObjectMapper objectMapper;
    private final RemediationRepository repository;
    private final TransactionTemplate transactionTemplate;
    /** 无状态纯 POI 生成器（不注册为 Spring Bean，直接实例化；POI 不能进 domain 包）。 */
    private final RemediationDocxWriter docxWriter = new RemediationDocxWriter();

    public RemediationAppService(AiGateway aiGateway, ObjectProvider<IssueReadPort> issueReadPortProvider,
                                 ProfileReadPort profilePort,
                                 AuditRecorder audit, CurrentUserProvider currentUserProvider,
                                 ObjectMapper objectMapper, RemediationRepository repository,
                                 TransactionTemplate transactionTemplate) {
        this.aiGateway = aiGateway;
        this.issueReadPortProvider = issueReadPortProvider;
        this.profilePort = profilePort;
        this.audit = audit;
        this.currentUserProvider = currentUserProvider;
        this.objectMapper = objectMapper;
        this.repository = repository;
        this.transactionTemplate = transactionTemplate;
    }

    /** 解析问题单端口；缺实现（issue 模块未部署）→ 503 中文提示。 */
    private IssueReadPort issuePort() {
        IssueReadPort port = issueReadPortProvider.getIfAvailable();
        if (port == null) {
            throw new ApiException(ErrorCode.REM_4001, "问题单模块尚未部署，暂无法读取问题单事实");
        }
        return port;
    }

    // ================================================================== 生成

    /**
     * 生成命令（F4-2 抽取的共用核心）：单条生成与批量行生成走同一套「读事实 → 调 AI → 事务写库」逻辑。
     *
     * @param issueId          问题单 id
     * @param actorId          发起人 userId
     * @param actorUsername    发起人用户名（审计用）
     * @param actorIsAdmin     发起人是否 ADMIN（ADMIN 可生成他人问题单的方案）
     * @param mode             LIVE（正式）/ DRAFT_REFERENCE（草稿参考）/ null（按问题单状态缺省）
     * @param supplement       补充说明（可空，拼进 AI 上下文）
     * @param ownerOverride    责任部门覆盖（可空，覆盖所有措施的 owner）
     * @param deadlineOverride 时限覆盖（可空，覆盖所有措施的 deadline）
     */
    public record GenerateCommand(long issueId, long actorId, String actorUsername, boolean actorIsAdmin,
                                  String mode, String supplement, String ownerOverride, String deadlineOverride) {
    }

    /** POST /api/remediations → 201 RemediationDto。 */
    public RemediationDto create(RemediationCreateRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = parseUserId(actor);

        // ① 入参校验（SAE-REM-1001 + fieldErrors）
        List<FieldErrorItem> errors = new ArrayList<>();
        String issueIdRaw = trimmed(request == null ? null : request.issueId());
        if (issueIdRaw.isEmpty()) {
            errors.add(new FieldErrorItem("issueId", request == null ? null : request.issueId(),
                    "issueId 不能为空"));
        }
        Long issueId = parseLongStrict(issueIdRaw);
        if (!issueIdRaw.isEmpty() && issueId == null) {
            errors.add(new FieldErrorItem("issueId", request.issueId(), "issueId 必须为数字字符串"));
        }
        String mode = normalizeMode(request == null ? null : request.mode());
        if (mode != null && !MODES.contains(mode)) {
            errors.add(new FieldErrorItem("mode", request.mode(),
                    "mode 取值仅限 LIVE（正式）或 DRAFT_REFERENCE（草稿参考）"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.REM_1001, "整改方案入参校验失败", errors);
        }
        long remediationId = generate(new GenerateCommand(issueId, userId, actor.username(), isAdmin(actor),
                mode, null, null, null));
        return detail(remediationId);
    }

    /**
     * 共用生成核心（单条与批量行同用）：读问题单事实 → 归属/状态/既有方案校验 → 调 F4 生成
     * → 事务写 remediation + v1 快照 + 审计。
     *
     * <p>事务边界：AI 调用不进事务；多表写包在一个事务里（批量任务处理器在 worker 线程逐行调用，
     * 无外层事务时即「每行一个短事务」）。</p>
     *
     * @return remediationId
     * @throws ApiException 问题单不存在/越权 → 404 REM-2001；未确认却要求 LIVE → 400 REM-1001；
     *                      已有未删除方案 → 409 REM-2002；关键事实缺失 → 400 REM-1001；AI 失败 → 透传 SAE-AI-4001..4005
     */
    public long generate(GenerateCommand command) {
        long issueId = command.issueId();
        long userId = command.actorId();

        // ② 问题单读取与归属校验（本人或 ADMIN；不存在/越权统一 404）
        IssueFacts facts = issuePort().issueFacts(issueId);
        if (facts == null) {
            throw new ApiException(ErrorCode.REM_2001, "问题单不存在：" + issueId);
        }
        if (facts.createdBy() != userId && !command.actorIsAdmin()) {
            throw new ApiException(ErrorCode.REM_2001, "问题单不存在：" + issueId);
        }

        // ③ mode 决策：缺省 = CONFIRMED ? LIVE : DRAFT_REFERENCE；未确认不能生成正式方案
        String mode = command.mode();
        if (mode == null) {
            mode = "CONFIRMED".equals(facts.state()) ? MODE_LIVE : MODE_DRAFT_REFERENCE;
        } else if (MODE_LIVE.equals(mode) && !"CONFIRMED".equals(facts.state())) {
            throw new ApiException(ErrorCode.REM_1001,
                    "问题单未确认（当前状态 " + facts.state() + "），只能生成草稿参考方案");
        }

        // ④ 同一问题已有未删除方案 → 409
        if (repository.existsActiveByIssue(issueId)) {
            throw new ApiException(ErrorCode.REM_2002, "该问题已存在整改方案");
        }

        // ⑤ 企业档案摘要（无档案不阻断，owner 由 AI 策略落【待确认责任部门】）；补充说明拼进上下文
        String profileSummary = profilePort.findByProjectId(facts.projectId())
                .map(RemediationAppService::buildProfileSummary)
                .orElse("");
        String supplement = trimmed(command.supplement());
        if (!supplement.isEmpty()) {
            profileSummary = profileSummary + "；补充说明：" + supplement;
        }
        if (profileSummary.length() > PROFILE_SUMMARY_MAX) {
            profileSummary = profileSummary.substring(0, PROFILE_SUMMARY_MAX);
        }

        // ⑥ 调 F4 生成（失败不抛）→ 失败按映射透传 AI 错误码
        if (facts.defect() == null || facts.defect().isBlank()) {
            // ai 契约要求 defect 非空（F4 生成的核心事实）；缺失属关键事实不足，不编造
            throw new ApiException(ErrorCode.REM_1001, "问题单缺少事项/缺陷（defect）事实，无法生成整改方案",
                    List.of(new FieldErrorItem("issueId", String.valueOf(issueId),
                            "请先在问题单中补充缺陷描述")));
        }
        F4RemediateCommand aiCommand = new F4RemediateCommand(
                "ISSUE-" + issueId,
                nz(facts.defect()), nz(facts.location()), nz(facts.objectName()), nz(facts.quantityText()),
                nz(facts.clauseNo()), nz(facts.clauseTitle()), nz(facts.clauseExcerpt()),
                nz(facts.ruleCode()), nz(facts.ruleLevel()), nz(facts.ruleSummary()),
                profileSummary, nz(facts.ruleLevel()));
        F4RemediateResult result = aiGateway.remediateF4(aiCommand);
        if (result == null || !result.succeeded()) {
            throw aiFailure(result);
        }
        List<MeasureDto> corrective = applyOverrides(toMeasures(result.corrective()),
                command.ownerOverride(), command.deadlineOverride());
        List<MeasureDto> preventive = applyOverrides(toMeasures(result.preventive()),
                command.ownerOverride(), command.deadlineOverride());
        List<MeasureDto> extraMeasures = applyOverrides(toMeasures(result.extraMeasures()),
                command.ownerOverride(), command.deadlineOverride());

        // ⑦ 多表写进一个事务：remediation + remediation_version v1 + 审计
        String snapshotJson = writeSnapshot(facts);
        String resolvedMode = mode;
        String actorUsername = command.actorUsername();
        long remediationId = transactionTemplate.execute(tx -> {
            long id = repository.insert(issueId, facts.projectId(), resolvedMode, snapshotJson, facts.clauseId(),
                    facts.clauseNo(), facts.ruleCode(), facts.ruleLevel(),
                    json(corrective), json(preventive), json(extraMeasures),
                    result.aiCallId(), result.promptVersion(), result.modelId(), userId);
            repository.insertVersion(id, 1, null, userId);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("remediationId", id);
            detail.put("issueId", issueId);
            detail.put("mode", resolvedMode);
            audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.REMEDIATION_GENERATED,
                    userId, actorUsername, "ISSUE", String.valueOf(issueId),
                    "生成整改方案（" + ("LIVE".equals(resolvedMode) ? "正式" : "草稿参考") + "）v1", detail));
            return id;
        });
        return remediationId;
    }

    /** 覆盖语义（m6-spec §3）：owner/deadline 覆盖非空时替换该组所有措施对应字段（只换文案，不编造姓名）。 */
    private static List<MeasureDto> applyOverrides(List<MeasureDto> measures, String ownerOverride,
                                                   String deadlineOverride) {
        boolean hasOwner = ownerOverride != null && !ownerOverride.isBlank();
        boolean hasDeadline = deadlineOverride != null && !deadlineOverride.isBlank();
        if (!hasOwner && !hasDeadline) {
            return measures;
        }
        List<MeasureDto> result = new ArrayList<>(measures.size());
        for (MeasureDto m : measures) {
            result.add(new MeasureDto(m.action(), m.object(), m.degree(),
                    hasOwner ? ownerOverride : m.owner(),
                    hasDeadline ? deadlineOverride : m.deadline(),
                    m.verification(), m.sourceLabel()));
        }
        return result;
    }

    // ================================================================== 查询

    /** GET /api/remediations：projectId/mine/page/pageSize；非 ADMIN 强制 mine=true。 */
    public com.sae.common.api.PageResponse<RemediationDto> list(String projectId, Boolean mine,
                                                                Integer page, Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = parseUserId(actor);
        boolean isAdmin = isAdmin(actor);
        boolean mineOnly = !isAdmin || Boolean.TRUE.equals(mine);
        com.sae.common.api.PageQuery pq = com.sae.common.api.PageQuery.of(page, pageSize);
        Long pid = parseLongStrict(trimmed(projectId)); // 非数字按未过滤处理（列表筛选宽容口径）
        long total = repository.count(pid, mineOnly ? userId : null);
        List<RemediationDto> items = repository
                .search(pid, mineOnly ? userId : null, pq.pageSize(), pq.offset())
                .stream()
                .map(row -> toDto(row, List.of())) // 列表不带版本历史（详情才返回）
                .toList();
        return com.sae.common.api.PageResponse.of(items, pq, total);
    }

    /** GET /api/remediations/{id}：详情 + 版本历史（本人或 ADMIN 否则 404）。 */
    public RemediationDto detail(long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return toDto(requireAccessible(id, actor), repository.versions(id));
    }

    // ================================================================== 编辑

    /** PATCH /api/remediations/{id}：If-Match 必带；三组措施整体替换 → 新版本。 */
    public RemediationDto update(long id, int expectedVersion, RemediationUpdateRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = parseUserId(actor);
        RemediationRow row = requireAccessible(id, actor);
        if (row.version() != expectedVersion) {
            throw ApiException.conflict(ErrorCode.REM_2004, "整改方案已被他人修改，请刷新后重试", row.version());
        }
        if (request == null) {
            throw new ApiException(ErrorCode.REM_1001, "请求体不能为空");
        }

        // 措施校验（SAE-REM-1001 + fieldErrors）：三组整体替换，changeNote ≤500
        List<FieldErrorItem> errors = new ArrayList<>();
        List<MeasureDto> corrective = request.corrective() == null
                ? readMeasures(row.corrective()) : validateMeasures(request.corrective(), "corrective", errors);
        List<MeasureDto> preventive = request.preventive() == null
                ? readMeasures(row.preventive()) : validateMeasures(request.preventive(), "preventive", errors);
        List<MeasureDto> extraMeasures = request.extraMeasures() == null
                ? readMeasures(row.extraMeasures()) : validateMeasures(request.extraMeasures(), "extraMeasures", errors);
        String changeNote = trimmed(request.changeNote());
        if (changeNote.length() > CHANGE_NOTE_MAX) {
            errors.add(new FieldErrorItem("changeNote", request.changeNote(),
                    "changeNote 去空白后长度不能超过 " + CHANGE_NOTE_MAX + " 个字符"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.REM_1001, "整改措施校验失败", errors);
        }

        int newVersion = row.version() + 1;
        transactionTemplate.executeWithoutResult(tx -> {
            // 先更新主行（版本快照从主行读当前措施），再写 remediation_version
            repository.updateMeasures(id, json(corrective), json(preventive), json(extraMeasures), newVersion);
            repository.insertVersion(id, newVersion, changeNote, userId);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("remediationId", id);
            detail.put("issueId", row.issueId());
            detail.put("fromVersion", row.version());
            detail.put("toVersion", newVersion);
            audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.REMEDIATION_UPDATED,
                    userId, actor.username(), "REMEDIATION", String.valueOf(id),
                    "更新整改方案至 v" + newVersion, detail));
        });
        return detail(id);
    }

    // ================================================================== 导出

    /** 导出结果（docx 字节 + RFC 5987 文件名）。 */
    public record ExportResult(byte[] content, String fileName) {
    }

    /** POST /api/remediations/{id}/export → docx 流。 */
    public ExportResult export(long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long userId = parseUserId(actor);
        RemediationRow row = requireAccessible(id, actor);

        // 问题单已作废 → 409（读最新状态；问题单已删则按生成时快照判断）
        IssueFacts facts = issuePort().issueFacts(row.issueId());
        JsonNode snapshot = readTree(row.issueSnapshot());
        String state = facts != null ? facts.state() : text(snapshot, "state");
        if ("VOIDED".equals(state)) {
            throw new ApiException(ErrorCode.REM_2003, "该问题已作废，方案不参与导出");
        }
        String evidenceStatus = facts != null ? facts.evidenceStatus() : text(snapshot, "evidenceStatus");

        // docx 数据（内容以生成时快照为准，不随问题单后续编辑漂移）
        List<Measure> corrective = toDocxMeasures(readMeasures(row.corrective()));
        List<Measure> preventive = toDocxMeasures(readMeasures(row.preventive()));
        List<Measure> extraMeasures = toDocxMeasures(readMeasures(row.extraMeasures()));
        List<String> flags = new ArrayList<>();
        if (MODE_DRAFT_REFERENCE.equals(row.mode())) {
            flags.add("草稿参考，未入台账");
        }
        if ("PENDING_EVIDENCE".equals(evidenceStatus)) {
            flags.add("证据待补");
        }
        if (repository.isClauseCustomUnverified(row.clauseId())) {
            flags.add("演示数据");
        }
        DocxData data = new DocxData("整改方案（演示）", buildSummaryRows(row, snapshot),
                corrective, preventive, extraMeasures, flags);
        byte[] content = docxWriter.write(data);

        transactionTemplate.executeWithoutResult(tx -> {
            repository.markExported(id, row.currentVersion());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("remediationId", id);
            detail.put("issueId", row.issueId());
            detail.put("exportedVersion", row.currentVersion());
            audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.REMEDIATION_EXPORTED,
                    userId, actor.username(), "REMEDIATION", String.valueOf(id),
                    "导出整改方案 docx（v" + row.currentVersion() + "）", detail));
        });
        String fileName = "整改方案-" + row.issueId() + "-v" + row.currentVersion() + ".docx";
        return new ExportResult(content, fileName);
    }

    // ================================================================== 内部组装

    private RemediationRow requireAccessible(long id, CurrentUser actor) {
        RemediationRow row = repository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.REM_2001, "整改方案不存在：" + id));
        if (row.createdBy() != parseUserId(actor) && !isAdmin(actor)) {
            throw new ApiException(ErrorCode.REM_2001, "整改方案不存在：" + id);
        }
        return row;
    }

    /** AI 失败映射：已知降级原因透传 SAE-AI-4001..4005；未知 → REM_4001（503）。 */
    private static ApiException aiFailure(F4RemediateResult result) {
        AiDegradeReason reason = result != null && result.degradeReason() != null
                ? result.degradeReason() : null;
        if (reason != null && DEGRADE_CODES.containsKey(reason)) {
            return new ApiException(DEGRADE_CODES.get(reason),
                    DEGRADE_MESSAGES.getOrDefault(reason, "AI 生成整改方案失败，请稍后重试"));
        }
        return new ApiException(ErrorCode.REM_4001, "整改方案 AI 生成失败，请稍后重试或人工填写措施");
    }

    private static IssueSummaryDto toIssueSummary(RemediationRow row, JsonNode snapshot) {
        return new IssueSummaryDto(
                text(snapshot, "state"),
                text(snapshot, "normalizedText"),
                text(snapshot, "clauseNo"),
                text(snapshot, "ruleCode"),
                decimal(text(snapshot, "points")),
                row.severity());
    }

    /** 问题摘要表行（规范文本/条款/规则等级/扣分/证据状态）。 */
    private static List<SummaryRow> buildSummaryRows(RemediationRow row, JsonNode snapshot) {
        List<SummaryRow> rows = new ArrayList<>();
        rows.add(new SummaryRow("规范文本", nz(text(snapshot, "normalizedText"))));
        String clauseNo = firstNonBlank(row.clauseNo(), text(snapshot, "clauseNo"));
        String clauseTitle = text(snapshot, "clauseTitle");
        rows.add(new SummaryRow("条款", clauseNo.isBlank() && clauseTitle.isBlank()
                ? "—" : (clauseNo + (clauseTitle.isBlank() ? "" : " " + clauseTitle))));
        rows.add(new SummaryRow("规则等级", RemediationDocxWriter.severityText(
                firstNonBlank(row.severity(), text(snapshot, "ruleLevel")))));
        rows.add(new SummaryRow("扣分", text(snapshot, "points").isBlank() ? "待人工核定" : text(snapshot, "points")));
        rows.add(new SummaryRow("证据状态", evidenceText(text(snapshot, "evidenceStatus"))));
        return rows;
    }

    private static String evidenceText(String evidenceStatus) {
        return switch (evidenceStatus == null ? "" : evidenceStatus) {
            case "PENDING_EVIDENCE" -> "证据待补";
            case "COMPLETE" -> "证据齐全";
            case "" -> "—";
            default -> evidenceStatus;
        };
    }

    private static List<Measure> toDocxMeasures(List<MeasureDto> measures) {
        return measures.stream()
                .map(m -> new Measure(m.action(), m.object(), m.degree(), m.owner(),
                        m.deadline(), m.verification(), m.sourceLabel()))
                .toList();
    }

    /** AI 返回措施 → DTO（清洗：截断 + sourceLabel 归一化，宁缺勿编）。 */
    private static List<MeasureDto> toMeasures(List<F4Measure> raw) {
        List<MeasureDto> result = new ArrayList<>();
        if (raw == null) {
            return result;
        }
        for (F4Measure m : raw) {
            if (m == null) {
                continue;
            }
            String source = SOURCE_LABELS.contains(m.sourceLabel()) ? m.sourceLabel() : DEFAULT_SOURCE_LABEL;
            result.add(new MeasureDto(truncate(nz(m.action()), TEXT_MAX), truncate(nz(m.object()), TEXT_MAX),
                    truncate(nz(m.degree()), SHORT_TEXT_MAX), truncate(nz(m.owner()), SHORT_TEXT_MAX),
                    truncate(nz(m.deadline()), SHORT_TEXT_MAX), truncate(nz(m.verification()), TEXT_MAX),
                    source));
        }
        return result;
    }

    /** PATCH 请求措施校验：≤20 条/组，action 必填，其余字段限长。 */
    private static List<MeasureDto> validateMeasures(List<MeasureDto> measures, String field,
                                                     List<FieldErrorItem> errors) {
        if (measures.size() > MEASURES_MAX) {
            errors.add(new FieldErrorItem(field, measures.size(), "每组措施不能超过 " + MEASURES_MAX + " 条"));
            return List.of();
        }
        List<MeasureDto> result = new ArrayList<>();
        for (int i = 0; i < measures.size(); i++) {
            MeasureDto m = measures.get(i);
            String where = field + "[" + i + "]";
            if (m == null) {
                errors.add(new FieldErrorItem(where, null, "措施条目不能为空"));
                continue;
            }
            String action = trimmed(m.action());
            if (action.isEmpty()) {
                errors.add(new FieldErrorItem(where + ".action", m.action(), "措施动作不能为空"));
            }
            if (action.length() > TEXT_MAX || nz(m.object()).length() > TEXT_MAX
                    || nz(m.verification()).length() > TEXT_MAX) {
                errors.add(new FieldErrorItem(where, null,
                        "action/object/verification 长度不能超过 " + TEXT_MAX + " 个字符"));
            }
            if (nz(m.degree()).length() > SHORT_TEXT_MAX || nz(m.owner()).length() > SHORT_TEXT_MAX
                    || nz(m.deadline()).length() > SHORT_TEXT_MAX) {
                errors.add(new FieldErrorItem(where, null,
                        "degree/owner/deadline 长度不能超过 " + SHORT_TEXT_MAX + " 个字符"));
            }
            String source = SOURCE_LABELS.contains(m.sourceLabel() == null ? "" : m.sourceLabel().trim()
                    .toUpperCase(Locale.ROOT))
                    ? m.sourceLabel().trim().toUpperCase(Locale.ROOT) : DEFAULT_SOURCE_LABEL;
            result.add(new MeasureDto(action, nz(m.object()), nz(m.degree()), nz(m.owner()),
                    nz(m.deadline()), nz(m.verification()), source));
        }
        return result;
    }

    private List<MeasureDto> readMeasures(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<MeasureDto> measures = objectMapper.readValue(json, new TypeReference<List<MeasureDto>>() { });
            return measures == null ? List.of() : measures;
        } catch (RuntimeException ex) {
            log.warn("整改措施 JSON 解析失败，按空处理：{}", ex.getMessage());
            return List.of();
        }
    }

    private RemediationDto toDto(RemediationRow row, List<VersionRow> versions) {
        JsonNode snapshot = readTree(row.issueSnapshot());
        List<RemediationVersionDto> versionDtos = versions.stream()
                .map(v -> new RemediationVersionDto(v.version(), v.changeNote(), v.createdAt(),
                        String.valueOf(v.createdBy())))
                .toList();
        return new RemediationDto(
                String.valueOf(row.id()),
                String.valueOf(row.issueId()),
                String.valueOf(row.projectId()),
                row.mode(),
                MODE_DRAFT_REFERENCE.equals(row.mode()),
                toIssueSummary(row, snapshot),
                readMeasures(row.corrective()),
                readMeasures(row.preventive()),
                readMeasures(row.extraMeasures()),
                row.currentVersion(),
                versionDtos,
                row.aiCallId(),
                row.promptVersion(),
                row.modelId(),
                row.exportedAt(),
                row.exportedVersion(),
                row.version(),
                String.valueOf(row.createdBy()),
                row.createdAt(),
                row.updatedAt());
    }

    /** 生成时的问题单快照（导出与 DTO 摘要都从这里读，字段都可能为空）。 */
    private String writeSnapshot(IssueFacts facts) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("state", facts.state());
        snapshot.put("evidenceStatus", facts.evidenceStatus());
        snapshot.put("normalizedText", facts.normalizedText());
        snapshot.put("clauseNo", facts.clauseNo());
        snapshot.put("clauseTitle", facts.clauseTitle());
        snapshot.put("clauseExcerpt", facts.clauseExcerpt());
        snapshot.put("ruleCode", facts.ruleCode());
        snapshot.put("ruleLevel", facts.ruleLevel());
        snapshot.put("ruleSummary", facts.ruleSummary());
        snapshot.put("points", facts.points() == null ? null : facts.points().toPlainString());
        snapshot.put("pointsState", facts.pointsState());
        snapshot.put("defect", facts.defect());
        snapshot.put("location", facts.location());
        snapshot.put("objectName", facts.objectName());
        snapshot.put("quantityText", facts.quantityText());
        snapshot.put("issueVersion", facts.version());
        return json(new LinkedHashMap<>(snapshot));
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("整改方案 JSON 序列化失败", ex);
        }
    }

    private JsonNode readTree(String json) {
        if (json == null || json.isBlank()) {
            return tools.jackson.databind.node.NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            log.warn("问题单快照 JSON 解析失败，按空快照处理：{}", ex.getMessage());
            return tools.jackson.databind.node.NullNode.getInstance();
        }
    }

    /** 档案摘要（与 F2 解读同口径）：企业/场站、行业、业态、设备、岗位。 */
    private static String buildProfileSummary(ProfileSnapshot snapshot) {
        return "企业/场站：" + nz(snapshot.companyName()) + "；行业：" + nz(snapshot.industry())
                + "；业态：" + join(snapshot.businessTypes()) + "；设备：" + join(snapshot.equipments())
                + "；岗位：" + join(snapshot.posts());
    }

    private static String join(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        return String.join("、", values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(String::trim)
                .toList());
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static long parseUserId(CurrentUser actor) {
        return Long.parseLong(actor.userId());
    }

    private static String normalizeMode(String mode) {
        String trimmed = trimmed(mode);
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : (b == null ? "" : b);
    }

    private static java.math.BigDecimal decimal(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new java.math.BigDecimal(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.path(field).isString()) {
            return "";
        }
        return node.path(field).asString();
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 严格十进制整数（不合法返回 null）。 */
    public static Long parseLongStrict(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        if (value.isEmpty() || value.length() > 19) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
