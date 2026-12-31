package com.sae.issue.app;

import com.sae.ai.api.AiGateway;
import com.sae.ai.api.F3ExtractCommand;
import com.sae.ai.api.F3ExtractResult;
import com.sae.ai.api.F3FollowUp;
import com.sae.ai.api.F3Slot;
import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditQueryService;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.audit.api.AuditSearchQuery;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.common.infra.IdempotencyRepository;
import com.sae.common.infra.Replay;
import com.sae.issue.api.IssueConfirmResponse;
import com.sae.issue.api.IssueDto;
import com.sae.issue.api.TimelineItemDto;
import com.sae.issue.domain.Followup;
import com.sae.issue.domain.IssueStateMachine;
import com.sae.issue.domain.MissingReasons;
import com.sae.issue.domain.NormalizedComposer;
import com.sae.issue.domain.SlotKeys;
import com.sae.issue.domain.SlotValue;
import com.sae.issue.infra.IssueRepository;
import com.sae.issue.infra.IssueRepository.IssueRow;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.project.api.ProfileReadPort;
import com.sae.project.api.ProfileReadPort.ProfileSnapshot;
import com.sae.rule.api.RuleEnginePort;
import com.sae.rule.api.RuleQueryPort;
import com.sae.rule.api.RuleQueryPort.RuleDetail;
import com.sae.rule.api.RuleScoreCommand;
import com.sae.rule.api.RuleScoreResult;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * F3 问题单用例编排（m5-spec §B1）：创建 → AI 抽取（宁缺勿编）→ 追问补充 → 挂用条款/规则并计分
 * → 提交复核 → 确认入台账（幂等）/驳回 → 作废/复制/后补证据；规范文本与扣分在任何事实变化后确定性重算。
 *
 * <p>关键口径：</p>
 * <ul>
 *   <li>抽取走 {@link AiGateway#extractF3}（失败不抛：保留原状态并降级，见 extract）；档案摘要与 F1/F2 同款；</li>
 *   <li>规范化文本不调 LLM：{@link NormalizedComposer} 按已确认槽拼句 + 【待补充：X】占位；</li>
 *   <li>扣分经 {@link RuleEnginePort}；计算式随 rule_snapshot 一并落库（无 missing 独立列，
 *       读取时按 {@link MissingReasons} 确定性重导出）；</li>
 *   <li>confirm/void/copy 用 {@link IdempotencyRepository}（scope=ISSUE_CONFIRM/ISSUE_VOID/ISSUE_COPY），
 *       key = {@code scope:userId:Idempotency-Key}；confirm 事务内 {@code INSERT issue_ledger ... ON CONFLICT DO NOTHING}；</li>
 *   <li>权限：非 ADMIN 只能读/操作本人问题单（越权统一 404 SAE-ISSUE-2001），列表强制 mine=true；</li>
 *   <li>审计与业务同事务（@Transactional）。</li>
 * </ul>
 */
@Service
public class IssueAppService {

    private static final Logger log = LoggerFactory.getLogger(IssueAppService.class);
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private static final int INPUT_TEXT_MIN = 2;
    private static final int INPUT_TEXT_MAX = 2000;
    private static final int SLOT_VALUE_MAX = 500;
    private static final int REASON_MAX = 500;
    private static final int EVIDENCE_MAX_ITEMS = 10;
    private static final int EVIDENCE_DESC_MAX = 200;
    private static final int TIMELINE_LIMIT = 50;
    private static final Set<String> STATES = Set.of("DRAFT", "PENDING_FACTS", "AI_GENERATED",
            "PENDING_REVIEW", "CONFIRMED", "REJECTED", "VOIDED");

    private final IssueRepository issues;
    private final RuleEnginePort ruleEngine;
    private final RuleQueryPort rulePort;
    private final KbRetrievalPort kbPort;
    private final ProfileReadPort profilePort;
    private final AiGateway aiGateway;
    private final IdempotencyRepository idempotency;
    private final AuditRecorder audit;
    private final AuditQueryService auditQuery;
    private final CurrentUserProvider currentUserProvider;
    private final ObjectMapper objectMapper;

    public IssueAppService(IssueRepository issues, RuleEnginePort ruleEngine, RuleQueryPort rulePort,
                           KbRetrievalPort kbPort, ProfileReadPort profilePort, AiGateway aiGateway,
                           IdempotencyRepository idempotency, AuditRecorder audit, AuditQueryService auditQuery,
                           CurrentUserProvider currentUserProvider, ObjectMapper objectMapper) {
        this.issues = issues;
        this.ruleEngine = ruleEngine;
        this.rulePort = rulePort;
        this.kbPort = kbPort;
        this.profilePort = profilePort;
        this.aiGateway = aiGateway;
        this.idempotency = idempotency;
        this.audit = audit;
        this.auditQuery = auditQuery;
        this.currentUserProvider = currentUserProvider;
        this.objectMapper = objectMapper;
    }

    // ================================================================== 查询

    @Transactional(readOnly = true)
    public IssueDto get(long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return toDto(loadOwned(id, actor));
    }

    @Transactional(readOnly = true)
    public PageResponse<IssueDto> list(String state, Long projectId, Boolean mine, String q,
                                       Integer page, Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        boolean admin = isAdmin(actor);
        List<String> states = parseStates(state);
        // 非 ADMIN 强制只看本人（m5-spec §B1）
        boolean mineOnly = admin ? Boolean.TRUE.equals(mine) : true;
        Long createdBy = mineOnly ? userId(actor) : null;
        PageQuery pageQuery = PageQuery.of(page, pageSize);
        long total = issues.count(states, projectId, createdBy, blankToNull(q));
        List<IssueDto> items = total == 0
                ? List.of()
                : issues.search(states, projectId, createdBy, blankToNull(q), pageQuery.pageSize(), pageQuery.offset())
                        .stream().map(this::toDto).toList();
        return PageResponse.of(items, pageQuery, total);
    }

    /** 时间轴：audit_event（target_type='issue'）时间倒序 ≤50 条；before/after 取审计 detail。 */
    @Transactional(readOnly = true)
    public List<TimelineItemDto> timeline(long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        loadOwned(id, actor);
        PageResponse<com.sae.audit.api.AuditEventDto> page = auditQuery.search(new AuditSearchQuery(
                new PageQuery(1, TIMELINE_LIMIT), null, null, null, "issue", String.valueOf(id), null, null));
        List<TimelineItemDto> items = new ArrayList<>();
        for (com.sae.audit.api.AuditEventDto event : page.items()) {
            JsonNode detail = toJsonNode(event.detail());
            items.add(new TimelineItemDto(display(event.createdAt()), event.eventType(),
                    event.actorUsername() == null ? "" : event.actorUsername(), event.summary(),
                    detail == null ? null : textOrNull(detail, "before"),
                    detail == null ? null : textOrNull(detail, "after")));
        }
        return List.copyOf(items);
    }

    // ================================================================== 创建 / 抽取 / 补充 / 编辑

    @Transactional
    public IssueDto create(String projectIdText, String inputText) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        List<FieldErrorItem> errors = new ArrayList<>();
        Long projectId = parsePositiveLong(projectIdText, "projectId", errors);
        String text = inputText == null ? "" : inputText.strip();
        if (text.length() < INPUT_TEXT_MIN || text.length() > INPUT_TEXT_MAX) {
            errors.add(new FieldErrorItem("inputText", text,
                    "inputText 长度须在 " + INPUT_TEXT_MIN + "–" + INPUT_TEXT_MAX + " 个字符之间"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.ISSUE_1001, "问题单入参校验失败", errors);
        }
        ProfileSnapshot profile = profilePort.findByProjectId(projectId)
                .orElseThrow(() -> new ApiException(ErrorCode.ISSUE_2001, "项目不存在：" + projectIdText));
        IssueRow row = issues.insert(projectId, profile.profileId(), profile.profileVersion(), text, userId(actor));
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_CREATED, userId(actor),
                actor.username(), "issue", String.valueOf(row.id()), "新建问题单（口语描述 " + text.length() + " 字）"));
        return toDto(row);
    }

    /** 同步 AI 抽取：成功 → 合并槽位并推进状态；失败 → 不抛异常，保持原状态（宁缺勿编降级）。 */
    @Transactional
    public IssueDto extract(long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwnedEditable(id, actor, IssueStateMachine.Action.EXTRACT);
        Map<String, SlotValue> slots = parseSlots(row.slotsJson());
        List<Followup> followups = parseFollowups(row.followupsJson());

        String profileSummary = buildProfileSummary(row);
        F3ExtractResult result = aiGateway.extractF3(
                new F3ExtractCommand(row.inputText(), profileSummary, clauseNoPathOf(row)));
        boolean succeeded = result != null && result.succeeded();
        String summary;
        if (succeeded) {
            for (F3Slot slot : result.slots()) {
                if (slot == null || slot.key() == null || !SlotKeys.ORDER.contains(slot.key())) {
                    continue;
                }
                if (slot.value() == null || slot.value().isBlank()) {
                    continue; // 宁缺勿编：空值槽不写入
                }
                slots.put(slot.key(), new SlotValue(slot.value().strip(),
                        slot.unit() == null || slot.unit().isBlank() ? null : slot.unit(),
                        "USER_INPUT", slot.explicit()));
            }
            followups = new ArrayList<>();
            for (F3FollowUp followUp : result.followups() == null ? List.<F3FollowUp>of() : result.followups()) {
                if (followUp != null && followUp.field() != null) {
                    followups.add(new Followup(followUp.field(), followUp.label(), followUp.why(),
                            followUp.inputType(), followUp.required(), followUp.options()));
                }
            }
            summary = "AI 六要素抽取完成（confidence=" + result.confidence() + "）";
        } else {
            // 失败不抛：保留既有槽位与状态，仅留痕（响应即当前问题单，前端可稍后重试）
            String reason = result == null || result.degradeReason() == null
                    ? "AI_OUTPUT_INVALID" : result.degradeReason().name();
            summary = "AI 抽取降级未生成（" + reason + "），已保留原始描述";
            log.warn("问题单 {} 抽取降级：{}", id, reason);
        }

        // 抽取成功：required 全齐 → AI_GENERATED，否则 PENDING_FACTS（降级失败保持原状态）
        String state = !succeeded ? row.state()
                : (NormalizedComposer.requiredComplete(slots) ? "AI_GENERATED" : "PENDING_FACTS");
        WorkingCopy copy = buildWorkingCopy(row, slots, followups, state, null,
                row.clauseId(), row.standardVersionId(), row.ruleId(), row.ruleCode(), null);
        IssueRow updated = applyWorkingCopy(row, copy, expectedVersionOf(row));
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_EXTRACTED, userId(actor),
                actor.username(), "issue", String.valueOf(id), summary));
        return toDto(updated);
    }

    /** 追问回答（可只填部分）：merge（source=FOLLOW_UP）→ 规范文本与扣分重算。 */
    @Transactional
    public IssueDto supplement(long id, List<Answer> answers, boolean saveAsDraft) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwnedEditable(id, actor, IssueStateMachine.Action.SUPPLEMENT);
        List<Answer> list = answers == null ? List.of() : answers;
        if (list.isEmpty() || list.size() > 12) {
            throw new ApiException(ErrorCode.ISSUE_1001, "追问回答须为 1–12 项",
                    List.of(new FieldErrorItem("answers", list.size(), "数量须在 1–12 之间")));
        }
        Map<String, SlotValue> slots = parseSlots(row.slotsJson());
        List<String> missingKeys = NormalizedComposer.missingKeys(slots);
        List<FieldErrorItem> errors = new ArrayList<>();
        for (Answer answer : list) {
            if (answer == null || answer.field() == null || !SlotKeys.ORDER.contains(answer.field())) {
                errors.add(new FieldErrorItem("field", answer == null ? null : answer.field(),
                        "field 必须是六要素槽位键之一：" + String.join("/", SlotKeys.ORDER)));
                continue;
            }
            String value = answer.value() == null ? "" : answer.value().strip();
            if (value.isEmpty() || value.length() > SLOT_VALUE_MAX) {
                errors.add(new FieldErrorItem(answer.field(), answer.value(),
                        "value 不能为空且不超过 " + SLOT_VALUE_MAX + " 个字符"));
                continue;
            }
            if (!missingKeys.contains(answer.field())) {
                errors.add(new FieldErrorItem(answer.field(), value, "该槽位已有确认值，如需修改请使用编辑（PATCH）"));
                continue;
            }
            if ("quantity".equals(answer.field()) && parseQuantity(value) == null) {
                errors.add(new FieldErrorItem("quantity", value, "数量必须是可以解析的数字"));
                continue;
            }
            if (answer.unit() != null && answer.unit().strip().length() > 16) {
                errors.add(new FieldErrorItem("unit", answer.unit(), "unit 长度不能超过 16 个字符"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.ISSUE_1001, "追问回答校验失败", errors);
        }
        for (Answer answer : list) {
            String value = answer.value().strip();
            if ("quantity".equals(answer.field())) {
                value = parseQuantity(value).toPlainString();
            }
            slots.put(answer.field(), new SlotValue(value,
                    answer.unit() == null || answer.unit().isBlank() ? null : answer.unit().strip(),
                    "FOLLOW_UP", true));
        }
        // 已回答字段从追问表单移除
        List<Followup> followups = parseFollowups(row.followupsJson()).stream()
                .filter(f -> list.stream().noneMatch(a -> a.field() != null && a.field().equals(f.field())))
                .toList();
        // 状态：saveAsDraft 保持原状态（待补充草稿）；否则 required 全齐 → AI_GENERATED
        String state = saveAsDraft ? row.state()
                : (NormalizedComposer.requiredComplete(slots) ? "AI_GENERATED" : "PENDING_FACTS");
        WorkingCopy copy = buildWorkingCopy(row, slots, followups, state, null,
                row.clauseId(), row.standardVersionId(), row.ruleId(), row.ruleCode(), null);
        IssueRow updated = applyWorkingCopy(row, copy, expectedVersionOf(row));
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_SUPPLEMENTED, userId(actor),
                actor.username(), "issue", String.valueOf(id),
                "追问补充 " + list.size() + " 项：" + list.stream().map(a -> a.field()).reduce((a, b) -> a + "、" + b).orElse("")));
        return toDto(updated);
    }

    /**
     * 编辑（PATCH，If-Match 必带）：槽值（source=USER_INPUT）/ 规范文本 / 条款 / 规则 / 数量单位；
     * 任何变化都触发规范文本与扣分重算。条款必须为已发布现行（否则 400）；规则同理。
     */
    @Transactional
    public IssueDto patch(long id, int expectedVersion, Map<String, SlotPatchInput> slots,
                          String normalizedText, String clauseIdText, String ruleIdText,
                          BigDecimal quantity, String unit) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwnedEditable(id, actor, IssueStateMachine.Action.PATCH);
        Map<String, SlotValue> current = parseSlots(row.slotsJson());
        Map<String, SlotValue> slotsNew = new LinkedHashMap<>(current);
        List<FieldErrorItem> errors = new ArrayList<>();

        if (slots != null) {
            for (Map.Entry<String, SlotPatchInput> entry : slots.entrySet()) {
                String key = entry.getKey();
                SlotPatchInput patch = entry.getValue();
                if (!SlotKeys.ORDER.contains(key)) {
                    errors.add(new FieldErrorItem("slots." + key, key,
                            "槽位键必须是六要素之一：" + String.join("/", SlotKeys.ORDER)));
                    continue;
                }
                if (patch == null || patch.value() == null || patch.value().isBlank()) {
                    errors.add(new FieldErrorItem("slots." + key, patch == null ? null : patch.value(),
                            "槽位值不能为空（如需清空请复制为新草稿）"));
                    continue;
                }
                if (patch.value().strip().length() > SLOT_VALUE_MAX) {
                    errors.add(new FieldErrorItem("slots." + key, patch.value(),
                            "槽位值不能超过 " + SLOT_VALUE_MAX + " 个字符"));
                    continue;
                }
                if ("quantity".equals(key) && parseQuantity(patch.value().strip()) == null) {
                    errors.add(new FieldErrorItem("slots." + key, patch.value(), "数量必须是可以解析的数字"));
                    continue;
                }
                slotsNew.put(key, new SlotValue("quantity".equals(key)
                        ? parseQuantity(patch.value().strip()).toPlainString() : patch.value().strip(),
                        patch.unit() == null || patch.unit().isBlank()
                                ? current.get(key) == null ? null : current.get(key).unit()
                                : patch.unit().strip(),
                        "USER_INPUT", true));
            }
        }
        Long clauseId = row.clauseId();
        Long standardVersionId = row.standardVersionId();
        if (clauseIdText != null) {
            clauseId = parsePositiveLong(clauseIdText, "clauseId", errors);
            if (clauseId != null) {
                var clause = kbPort.clauseForInterpret(clauseId);
                if (clause == null) {
                    errors.add(new FieldErrorItem("clauseId", clauseIdText, "条款不存在或非已发布现行条款"));
                } else {
                    standardVersionId = clause.standardVersionId();
                }
            }
        }
        Long ruleId = row.ruleId();
        if (ruleIdText != null) {
            ruleId = parsePositiveLong(ruleIdText, "ruleId", errors);
            if (ruleId != null && rulePort.findPublishedCurrentById(ruleId).isEmpty()) {
                errors.add(new FieldErrorItem("ruleId", ruleIdText, "规则不存在或未发布/非现行"));
            }
        }
        if (quantity != null && quantity.signum() < 0) {
            errors.add(new FieldErrorItem("quantity", quantity, "数量不能为负数"));
        }
        String unitNew = unit == null || unit.isBlank() ? null : unit.strip();
        if (unitNew != null && unitNew.length() > 16) {
            errors.add(new FieldErrorItem("unit", unit, "unit 长度不能超过 16 个字符"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.ISSUE_1001, "问题单编辑校验失败", errors);
        }

        // 数量：顶层 quantity 优先，其次槽位 quantity
        String quantityValue = quantity != null ? quantity.toPlainString()
                : slotsNew.get("quantity") != null ? slotsNew.get("quantity").value() : null;
        String unitValue = unitNew != null ? unitNew
                : slotsNew.get("quantity") != null ? slotsNew.get("quantity").unit() : row.unit();
        if (quantityValue != null) {
            slotsNew.put("quantity", new SlotValue(quantityValue, unitValue, "USER_INPUT", true));
        }
        WorkingCopy copy = buildWorkingCopy(row, slotsNew, parseFollowups(row.followupsJson()), row.state(),
                normalizedText == null || normalizedText.isBlank() ? null : normalizedText.strip(),
                clauseId, standardVersionId, ruleId, row.ruleCode(), null);
        IssueRow updated = applyWorkingCopy(row, copy, expectedVersion);
        if (updated == null) {
            throw ApiException.conflict(ErrorCode.ISSUE_2003, "问题单已被他人修改，请刷新后重试", row.version());
        }
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_UPDATED, userId(actor),
                actor.username(), "issue", String.valueOf(id), "编辑问题单并重算规范文本与扣分"));
        return toDto(updated);
    }

    // ================================================================== 扣分人工核定

    @Transactional
    public IssueDto scoreManual(long id, BigDecimal points, BigDecimal selectedPoints, String reason) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwned(id, actor);
        checkState(row.state(), IssueStateMachine.Action.SCORE_MANUAL);
        String reasonText = reason == null ? "" : reason.strip();
        if (reasonText.isEmpty() || reasonText.length() > REASON_MAX) {
            throw new ApiException(ErrorCode.ISSUE_1001, "人工调分必须填写原因（≤ " + REASON_MAX + " 字）",
                    List.of(new FieldErrorItem("reason", reason, "必填，1–" + REASON_MAX + " 字")));
        }
        BigDecimal chosen = selectedPoints != null ? selectedPoints : points;
        if (chosen == null || chosen.signum() < 0) {
            throw new ApiException(ErrorCode.ISSUE_1001, "必须提供非负的 points 或 selectedPoints",
                    List.of(new FieldErrorItem("points", chosen, "非负数字")));
        }
        Map<String, SlotValue> slots = parseSlots(row.slotsJson());
        BigDecimal quantity = parseQuantity(slots.get("quantity") == null ? null : slots.get("quantity").value());
        ScoreUpdate score = recompute(row.ruleId(), row.ruleCode(), row.clauseId(), quantity, row.unit());

        if ("PENDING_MANUAL".equals(row.pointsState()) && score.min() != null && score.max() != null) {
            // 区间规则：选择值必须落在 [min, max] 内（绝不允许出区间的具体分）
            if (chosen.compareTo(score.min()) < 0 || chosen.compareTo(score.max()) > 0) {
                throw new ApiException(ErrorCode.ISSUE_1001,
                        "人工选择分值必须在区间 " + score.min().stripTrailingZeros().toPlainString()
                                + "–" + score.max().stripTrailingZeros().toPlainString() + " 内",
                        List.of(new FieldErrorItem("selectedPoints", chosen, "超出区间 [" + score.min().toPlainString()
                                + ", " + score.max().toPlainString() + "]")));
            }
        }
        IssueRow updated = issues.updateManualScore(row.id(), row.version(), chosen, chosen, reasonText,
                "MANUAL_ADJUSTED").orElse(null);
        if (updated == null) {
            throw ApiException.conflict(ErrorCode.ISSUE_2003, "问题单已被他人修改，请刷新后重试", row.version());
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("before", row.points() == null ? null : row.points().toPlainString());
        detail.put("beforeState", row.pointsState());
        detail.put("after", chosen.toPlainString());
        detail.put("afterState", "MANUAL_ADJUSTED");
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.ISSUE_SCORE_MANUAL, userId(actor),
                actor.username(), "issue", String.valueOf(id),
                "人工核定扣分：" + displayPoints(row.points()) + " → " + chosen.stripTrailingZeros().toPlainString()
                        + " 分", detail));
        return toDto(updated);
    }

    // ================================================================== 状态推进

    /** 提交复核：关键事实 + 条款 + 扣分校验（risk 可缺）→ PENDING_REVIEW。 */
    @Transactional
    public IssueDto submitReview(long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwned(id, actor);
        checkState(row.state(), IssueStateMachine.Action.SUBMIT_REVIEW);
        assertSubmittable(row, parseSlots(row.slotsJson()));
        IssueRow updated = issues.updateState(row.id(), row.version(), "PENDING_REVIEW", null, null)
                .orElseThrow(() -> ApiException.conflict(ErrorCode.ISSUE_2003,
                        "问题单已被他人修改，请刷新后重试", row.version()));
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_SUBMITTED_REVIEW, userId(actor),
                actor.username(), "issue", String.valueOf(id), "提交复核"));
        return toDto(updated);
    }

    /**
     * 确认入台账（幂等）：事务内插入 issue_ledger（ON CONFLICT DO NOTHING）；
     * 台账已存在 → 幂等返回（replayed=true，不重复审计）。
     */
    @Transactional
    public ConfirmOutcome confirm(long id, String idempotencyKey) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwned(id, actor);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.strip();
        Replay replay = null;
        if (key != null) {
            replay = idempotency.reserve(idemKey(key, "ISSUE_CONFIRM", userId(actor)), "ISSUE_CONFIRM",
                    requestHash("POST:/api/issues/" + id + "/confirm", ""), userId(actor));
            if (replay.replayed()) {
                // 重放首次响应，但 replayed 标志反映本次调用语义（首次落库为 false）
                ObjectNode body = replay.body() instanceof ObjectNode node ? node : null;
                if (body != null) {
                    body.put("replayed", true);
                }
                return new ConfirmOutcome(replay.statusCode(), body, true);
            }
        }
        checkState(row.state(), IssueStateMachine.Action.CONFIRM);
        Map<String, SlotValue> slots = parseSlots(row.slotsJson());
        assertSubmittable(row, slots);
        List<String> pendingEvidence = new ArrayList<>();
        String evidenceStatus = "COMPLETE";
        if (parseEvidence(row.evidenceJson()).isEmpty()) {
            evidenceStatus = "PENDING_EVIDENCE";
            pendingEvidence = defaultPendingEvidence(slots);
        }
        IssueRow confirmed = issues.markConfirmed(row.id(), row.version(), evidenceStatus,
                stringsToArray(pendingEvidence).toString(), userId(actor))
                .orElseThrow(() -> ApiException.conflict(ErrorCode.ISSUE_2003,
                        "问题单已被他人修改或已确认", row.version()));
        RuleSnapshotView snapshot = snapshotView(confirmed.ruleSnapshotJson());
        Long ledgerId = issues.insertLedger(confirmed, snapshot.issueType(), snapshot.severity(),
                snapshot.clauseNo(), userId(actor));
        boolean replayed = ledgerId == null;
        if (replayed) {
            ledgerId = issues.findLedgerIdByIssueId(id);
        } else {
            audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_CONFIRMED, userId(actor),
                    actor.username(), "issue", String.valueOf(id),
                    "确认问题单入台账（ledgerId=" + ledgerId + "）"));
        }
        IssueConfirmResponse body = IssueConfirmResponse.of(toDto(confirmed),
                String.valueOf(ledgerId), replayed);
        if (key != null) {
            idempotency.complete(idemKey(key, "ISSUE_CONFIRM", userId(actor)), 200, body);
        }
        return new ConfirmOutcome(200, body, replayed);
    }

    /** 驳回（仅 PENDING_REVIEW；理由必填）→ REJECTED 终态，不入台账。 */
    @Transactional
    public IssueDto reject(long id, String reason) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwned(id, actor);
        checkState(row.state(), IssueStateMachine.Action.REJECT);
        String reasonText = requireReason(reason, "驳回");
        IssueRow updated = issues.updateState(row.id(), row.version(), "REJECTED", reasonText, null)
                .orElseThrow(() -> ApiException.conflict(ErrorCode.ISSUE_2003, "问题单已被他人修改", row.version()));
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_REJECTED, userId(actor),
                actor.username(), "issue", String.valueOf(id), "驳回复核：" + reasonText));
        return toDto(updated);
    }

    /** 作废（仅 CONFIRMED；理由必填；幂等）→ VOIDED 终态 + 同步台账行。 */
    @Transactional
    public VoidOutcome voidIssue(long id, String reason, String idempotencyKey) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwned(id, actor);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.strip();
        if (key != null) {
            Replay replay = idempotency.reserve(idemKey(key, "ISSUE_VOID", userId(actor)), "ISSUE_VOID",
                    requestHash("POST:/api/issues/" + id + "/void", reason), userId(actor));
            if (replay.replayed()) {
                return new VoidOutcome(replay.statusCode(), replay.body(), true);
            }
        }
        checkState(row.state(), IssueStateMachine.Action.VOID);
        String reasonText = requireReason(reason, "作废");
        IssueRow updated = issues.markVoided(row.id(), row.version(), reasonText)
                .orElseThrow(() -> ApiException.conflict(ErrorCode.ISSUE_2003, "问题单已被他人修改", row.version()));
        issues.updateLedgerVoided(id, reasonText);
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_VOIDED, userId(actor),
                actor.username(), "issue", String.valueOf(id), "作废问题单：" + reasonText));
        IssueDto dto = toDto(updated);
        if (key != null) {
            idempotency.complete(idemKey(key, "ISSUE_VOID", userId(actor)), 200, dto);
        }
        return new VoidOutcome(200, dto, false);
    }

    /** 复制为新草稿（CONFIRMED/REJECTED；幂等）：清空 time/location/object/quantity，扣分重置待补充。 */
    @Transactional
    public CopyOutcome copy(long id, String idempotencyKey) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwned(id, actor);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.strip();
        if (key != null) {
            Replay replay = idempotency.reserve(idemKey(key, "ISSUE_COPY", userId(actor)), "ISSUE_COPY",
                    requestHash("POST:/api/issues/" + id + "/copy", ""), userId(actor));
            if (replay.replayed()) {
                return new CopyOutcome(replay.statusCode(), replay.body(), true);
            }
        }
        checkState(row.state(), IssueStateMachine.Action.COPY);
        Map<String, SlotValue> slots = parseSlots(row.slotsJson());
        // 清空时间/地点/对象/数量的值（来源一并清空），保留 personnel/defect/risk 等复用价值字段
        List<String> cleared = List.of("time", "location", "object", "quantity");
        Map<String, SlotValue> copiedSlots = new LinkedHashMap<>();
        for (String key2 : SlotKeys.ORDER) {
            SlotValue value = slots.get(key2);
            if (value != null && value.present() && !cleared.contains(key2)) {
                copiedSlots.put(key2, value);
            }
        }
        // 重新生成追问：被清空的关键事实槽
        List<Followup> followups = new ArrayList<>();
        for (String missing : NormalizedComposer.missingKeys(copiedSlots)) {
            followups.add(new Followup(missing, SlotKeys.label(missing),
                    "复制自原问题单，该要素已清空待重新确认",
                    switch (missing) {
                        case "time" -> "DATE";
                        case "quantity" -> "NUMBER";
                        default -> "TEXT";
                    }, SlotKeys.isRequired(missing), null));
        }
        String normalizedText = NormalizedComposer.compose(copiedSlots);
        IssueRow copy = issues.insertCopy(row, serializeSlots(copiedSlots), serializeFollowups(followups),
                normalizedText, NormalizedComposer.missingRequiredCount(copiedSlots), userId(actor));
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.ISSUE_COPIED, userId(actor),
                actor.username(), "issue", String.valueOf(copy.id()),
                "复制问题单 #" + id + " 为新草稿（时间/地点/对象/数量已清空）",
                Map.of("sourceIssueId", String.valueOf(id))));
        IssueDto dto = toDto(copy);
        if (key != null) {
            idempotency.complete(idemKey(key, "ISSUE_COPY", userId(actor)), 201, dto);
        }
        return new CopyOutcome(201, dto, false);
    }

    /** 后补证据：追加 1–10 条描述；全部待补项都有对应补充后证据状态置 COMPLETE。 */
    @Transactional
    public IssueDto addEvidence(long id, List<String> descriptions) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        IssueRow row = loadOwned(id, actor);
        checkState(row.state(), IssueStateMachine.Action.ADD_EVIDENCE);
        List<String> items = descriptions == null ? List.of() : descriptions;
        if (items.isEmpty() || items.size() > EVIDENCE_MAX_ITEMS) {
            throw new ApiException(ErrorCode.ISSUE_1001, "证据条数须为 1–" + EVIDENCE_MAX_ITEMS,
                    List.of(new FieldErrorItem("items", items.size(), "数量须在 1–" + EVIDENCE_MAX_ITEMS + " 之间")));
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        for (String description : items) {
            if (description == null || description.strip().isEmpty()
                    || description.strip().length() > EVIDENCE_DESC_MAX) {
                errors.add(new FieldErrorItem("items[].description", description,
                        "每条描述须为 1–" + EVIDENCE_DESC_MAX + " 字"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.ISSUE_1001, "证据描述校验失败", errors);
        }
        ArrayNode evidence = parseEvidence(row.evidenceJson());
        int no = evidence.size();
        OffsetDateTime now = OffsetDateTime.now(DISPLAY_OFFSET);
        for (String description : items) {
            ObjectNode item = objectMapper.createObjectNode();
            item.put("no", ++no);
            item.put("description", description.strip());
            item.put("addedAt", now.toString());
            evidence.add(item);
        }
        List<String> pending = parsePendingEvidence(row.pendingEvidenceJson());
        boolean complete = pending.isEmpty() || evidence.size() >= pending.size();
        IssueRow updated = issues.updateEvidence(row.id(), row.version(),
                evidence.toString(), complete ? "COMPLETE" : "PENDING_EVIDENCE",
                complete ? "[]" : row.pendingEvidenceJson())
                .orElseThrow(() -> ApiException.conflict(ErrorCode.ISSUE_2003, "问题单已被他人修改", row.version()));
        audit.record(AuditRecord.of(AuditCategory.BUSINESS, AuditActions.ISSUE_EVIDENCE_ADDED, userId(actor),
                actor.username(), "issue", String.valueOf(id),
                "后补证据 " + items.size() + " 条" + (complete ? "（证据齐全）" : "（证据仍待补）")));
        return toDto(updated);
    }

    // ================================================================== 内部结构

    /** confirm/void/copy 的幂等响应（body 可为 record 或重放的 JsonNode）。 */
    public record ConfirmOutcome(int status, Object body, boolean replayed) {
    }

    public record VoidOutcome(int status, Object body, boolean replayed) {
    }

    public record CopyOutcome(int status, Object body, boolean replayed) {
    }

    /** PATCH/supplement 请求体的槽位补丁。 */
    public record SlotPatchInput(String value, String unit) {
    }

    /** supplement 单项回答。 */
    public record Answer(String field, String value, String unit) {
    }

    /** 工作副本（抽取/追问/编辑后的重算产物）。 */
    private record WorkingCopy(String state, String slotsJson, String followupsJson, String normalizedText,
                               Long clauseId, Long standardVersionId, Long ruleId, String ruleCode,
                               String snapshotJson, BigDecimal quantity, String unit,
                               BigDecimal points, String pointsState, int missingCount) {
    }

    /** 写时刻的计分产物（含写入 rule_snapshot 的 calculation 与 severity）。 */
    private record ScoreUpdate(String pointsState, BigDecimal points, String calculation,
                               String snapshotJson, BigDecimal min, BigDecimal max) {
    }

    /** 读取时从 rule_snapshot 提取的台账/展示字段。 */
    private record RuleSnapshotView(String issueType, String severity, String clauseNo, String scoringUnit,
                                    String calculation) {

        static final RuleSnapshotView EMPTY = new RuleSnapshotView(null, null, null, null, null);
    }

    // ------------------------------------------------------------------ 共用内部逻辑

    private WorkingCopy buildWorkingCopy(IssueRow row, Map<String, SlotValue> slots, List<Followup> followups,
                                         String state, String normalizedOverride, Long clauseId,
                                         Long standardVersionId, Long ruleId, String ruleCode,
                                         String snapshotOverride) {
        String normalizedText = normalizedOverride != null ? normalizedOverride
                : NormalizedComposer.compose(slots);
        BigDecimal quantity = parseQuantity(slots.get("quantity") == null ? null : slots.get("quantity").value());
        String unit = slots.get("quantity") != null ? slots.get("quantity").unit() : null;
        ScoreUpdate score;
        if (snapshotOverride != null) {
            score = new ScoreUpdate(row.pointsState(), row.points(), null, snapshotOverride, null, null);
        } else {
            score = recompute(ruleId, ruleCode, clauseId, quantity, unit);
        }
        return new WorkingCopy(state, serializeSlots(slots), serializeFollowups(followups), normalizedText,
                clauseId, standardVersionId, ruleId, ruleCode, score.snapshotJson(),
                quantity, unit, score.points(), score.pointsState(),
                NormalizedComposer.missingRequiredCount(slots));
    }

    private IssueRow applyWorkingCopy(IssueRow row, WorkingCopy copy, int expectedVersion) {
        IssueRow updated = issues.updateWorkingCopy(row.id(), expectedVersion, copy.state(), copy.slotsJson(),
                copy.followupsJson(), copy.normalizedText(), copy.clauseId(), copy.standardVersionId(),
                copy.ruleId(), copy.ruleCode(), copy.snapshotJson(), copy.quantity(), copy.unit(),
                copy.points(), copy.pointsState(), copy.missingCount()).orElse(null);
        if (updated == null) {
            throw ApiException.conflict(ErrorCode.ISSUE_2003, "问题单已被他人修改，请刷新后重试", row.version());
        }
        return updated;
    }

    /** 调规则引擎计分；rule_snapshot 附加 calculation/severity/scoringUnit 便于读侧组装与台账落库。 */
    private ScoreUpdate recompute(Long ruleId, String ruleCode, Long clauseId,
                                  BigDecimal quantity, String unit) {
        Long clauseForLookup = (ruleId == null && (ruleCode == null || ruleCode.isBlank())) ? clauseId : null;
        RuleScoreCommand command = new RuleScoreCommand(ruleId, ruleCode, clauseForLookup, quantity, unit);
        RuleScoreResult result = ruleEngine.evaluate(command);
        String snapshotJson = null;
        if (result.ruleSnapshot() != null) {
            ObjectNode wrapped = objectMapper.createObjectNode();
            wrapped.set("rule", result.ruleSnapshot());
            wrapped.put("calculation", result.calculation());
            if (result.severity() != null) {
                wrapped.put("severity", result.severity());
            }
            if (result.issueType() != null) {
                wrapped.put("issueType", result.issueType());
            }
            JsonNode unitNode = result.ruleSnapshot().path("scoringUnit");
            if (!unitNode.isMissingNode() && unitNode.isString()) {
                wrapped.put("scoringUnit", unitNode.asString());
            }
            snapshotJson = wrapped.toString();
        }
        return new ScoreUpdate(result.pointsState(), result.points(), result.calculation(),
                snapshotJson, result.min(), result.max());
    }

    /** 提交/确认前校验：关键事实齐全、条款已挂、扣分已定（PENDING_MANUAL 需人工理由）。 */
    private void assertSubmittable(IssueRow row, Map<String, SlotValue> slots) {
        List<String> missingFacts = new ArrayList<>();
        for (String key : SlotKeys.REQUIRED) {
            SlotValue value = slots.get(key);
            if (value == null || !value.present()) {
                missingFacts.add(SlotKeys.label(key));
            }
        }
        if (row.clauseId() == null) {
            throw new ApiException(ErrorCode.ISSUE_2002,
                    "未匹配到已发布条款，请人工选择后提交");
        }
        if (!missingFacts.isEmpty()) {
            throw new ApiException(ErrorCode.ISSUE_2002,
                    "关键事实缺失，请补充后再提交：" + String.join("、", missingFacts));
        }
        boolean scoreReady = "CALCULATED".equals(row.pointsState()) || "MANUAL_ADJUSTED".equals(row.pointsState())
                || ("PENDING_MANUAL".equals(row.pointsState())
                        && row.manualReason() != null && !row.manualReason().isBlank());
        if (!scoreReady) {
            String detail = "PENDING_MANUAL".equals(row.pointsState())
                    ? "区间扣分尚未人工核定，请先在区间内选择分值或填写核定理由"
                    : "扣分尚未确定（" + row.pointsState() + "），请补齐数量/计分单位或挂用评分规则";
            throw new ApiException(ErrorCode.ISSUE_2002, detail);
        }
    }

    private IssueRow loadOwned(long id, CurrentUser actor) {
        IssueRow row = issues.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCode.ISSUE_2001, "问题单不存在：" + id));
        if (!isAdmin(actor) && row.createdBy() != userId(actor)) {
            // 越权统一 404，不暴露资源存在性
            throw new ApiException(ErrorCode.ISSUE_2001, "问题单不存在：" + id);
        }
        return row;
    }

    private IssueRow loadOwnedEditable(long id, CurrentUser actor, IssueStateMachine.Action action) {
        IssueRow row = loadOwned(id, actor);
        checkState(row.state(), action);
        return row;
    }

    /** 状态机校验：非法转移统一翻译为 409 SAE-ISSUE-2002（detail 为状态机给出的中文原因）。 */
    private static void checkState(String state, IssueStateMachine.Action action) {
        try {
            IssueStateMachine.check(state, action);
        } catch (IllegalStateException ex) {
            throw new ApiException(ErrorCode.ISSUE_2002, ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ DTO 组装

    private IssueDto toDto(IssueRow row) {
        Map<String, SlotValue> slots = parseSlots(row.slotsJson());
        List<IssueDto.SlotDto> slotDtos = new ArrayList<>();
        for (String key : SlotKeys.ORDER) {
            SlotValue value = slots.get(key);
            slotDtos.add(new IssueDto.SlotDto(key, SlotKeys.label(key),
                    value == null ? null : value.value(),
                    value == null ? null : value.unit(),
                    value == null ? null : value.source(),
                    value != null && value.explicit()));
        }
        List<IssueDto.FollowupDto> followups = parseFollowups(row.followupsJson()).stream()
                .map(f -> new IssueDto.FollowupDto(f.field(), f.label(), f.why(), f.inputType(),
                        f.required(), f.options()))
                .toList();
        List<String> placeholders = NormalizedComposer.placeholders(slots);

        IssueDto.ClauseRef clause = null;
        if (row.clauseId() != null) {
            var c = kbPort.clauseForInterpret(row.clauseId());
            if (c != null) {
                clause = new IssueDto.ClauseRef(String.valueOf(c.clauseId()), c.clauseNo(), c.clauseTitle(),
                        c.standardNo(), c.versionLabel(), c.effectStatus());
            }
        }
        IssueDto.RuleRef rule = null;
        String severity = null;
        if (row.ruleId() != null) {
            RuleDetail detail = rulePort.findPublishedCurrentById(row.ruleId()).orElse(null);
            if (detail != null) {
                severity = severityOf(detail.level());
                rule = new IssueDto.RuleRef(String.valueOf(detail.ruleId()), detail.ruleCode(),
                        detail.ruleVersion(), detail.title(), detail.scoringUnit(), detail.calcMode(),
                        detail.unitPoints(), detail.rangeMin(), detail.rangeMax(), detail.maxPoints(),
                        detail.level(), severity);
            }
        }

        RuleSnapshotView snapshot = snapshotView(row.ruleSnapshotJson());
        List<String> missing = MissingReasons.derive(row.pointsState(), row.ruleSnapshotJson() != null,
                snapshot.scoringUnit(),
                slots.get("quantity") == null ? null : slots.get("quantity").value(),
                parseQuantity(slots.get("quantity") == null ? null : slots.get("quantity").value()) != null,
                row.unit());
        return new IssueDto(String.valueOf(row.id()), String.valueOf(row.projectId()), row.state(),
                row.evidenceStatus(), row.inputText(), List.copyOf(slotDtos), followups, row.normalizedText(),
                placeholders, clause, rule, row.quantity(), row.unit(), row.points(), row.pointsState(),
                calculationOf(row, missing), missing, parseEvidenceDtos(row.evidenceJson()),
                parsePendingEvidence(row.pendingEvidenceJson()),
                row.sourceIssueId() == null ? null : String.valueOf(row.sourceIssueId()),
                row.rejectReason(), row.voidReason(), display(row.confirmedAt()), row.version(),
                String.valueOf(row.createdBy()), display(row.createdAt()), display(row.updatedAt()));
    }

    /** 计算式：人工核定 → 人工口径；有快照 → 写入时固化的计算式；否则按缺失原因提示。 */
    private String calculationOf(IssueRow row, List<String> missing) {
        if ("MANUAL_ADJUSTED".equals(row.pointsState())) {
            return "人工核定 " + displayPoints(row.points()) + " 分"
                    + (row.manualReason() == null || row.manualReason().isBlank()
                            ? "" : "（理由：" + row.manualReason() + "）");
        }
        RuleSnapshotView snapshot = snapshotView(row.ruleSnapshotJson());
        if (snapshot.calculation() != null) {
            return snapshot.calculation();
        }
        if (missing.isEmpty()) {
            return null;
        }
        return "扣分待定：" + String.join("；", missing);
    }

    private List<IssueDto.EvidenceDto> parseEvidenceDtos(String json) {
        ArrayNode array = parseEvidence(json);
        List<IssueDto.EvidenceDto> items = new ArrayList<>();
        for (JsonNode node : array) {
            items.add(new IssueDto.EvidenceDto(node.path("no").asInt(0),
                    node.path("description").isString() ? node.path("description").asString() : "",
                    display(parseTime(node.path("addedAt").asString(null)))));
        }
        return List.copyOf(items);
    }

    private ArrayNode parseEvidence(String json) {
        JsonNode node = readJson(json);
        return node != null && node.isArray() ? (ArrayNode) node : objectMapper.createArrayNode();
    }

    private List<String> parsePendingEvidence(String json) {
        JsonNode node = readJson(json);
        List<String> items = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                if (item.isString()) {
                    items.add(item.asString());
                }
            }
        }
        return List.copyOf(items);
    }

    private RuleSnapshotView snapshotView(String snapshotJson) {
        JsonNode node = readJson(snapshotJson);
        if (node == null || !node.isObject()) {
            return RuleSnapshotView.EMPTY;
        }
        return new RuleSnapshotView(textOrNull(node, "issueType"), textOrNull(node, "severity"),
                textOrNull(node, "clauseNo"), textOrNull(node, "scoringUnit"), textOrNull(node, "calculation"));
    }

    // ------------------------------------------------------------------ JSON / 解析工具

    private Map<String, SlotValue> parseSlots(String json) {
        Map<String, SlotValue> slots = new LinkedHashMap<>();
        JsonNode node = readJson(json);
        if (node != null && node.isObject()) {
            for (String key : SlotKeys.ORDER) {
                JsonNode slotNode = node.path(key);
                if (slotNode.isObject()) {
                    slots.put(key, new SlotValue(textOrNull(slotNode, "value"), textOrNull(slotNode, "unit"),
                            textOrNull(slotNode, "source"),
                            slotNode.path("explicit").isBoolean() && slotNode.path("explicit").asBoolean(false)));
                }
            }
        }
        return slots;
    }

    private String serializeSlots(Map<String, SlotValue> slots) {
        ObjectNode root = objectMapper.createObjectNode();
        for (Map.Entry<String, SlotValue> entry : slots.entrySet()) {
            ObjectNode node = root.putObject(entry.getKey());
            if (entry.getValue().value() != null) {
                node.put("value", entry.getValue().value());
            }
            if (entry.getValue().unit() != null) {
                node.put("unit", entry.getValue().unit());
            }
            if (entry.getValue().source() != null) {
                node.put("source", entry.getValue().source());
            }
            node.put("explicit", entry.getValue().explicit());
        }
        return root.toString();
    }

    private List<Followup> parseFollowups(String json) {
        JsonNode node = readJson(json);
        List<Followup> followups = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                if (!item.isObject() || !item.path("field").isString()) {
                    continue;
                }
                followups.add(new Followup(item.path("field").asString(), textOrNull(item, "label"),
                        textOrNull(item, "why"), textOrNull(item, "inputType"),
                        item.path("required").asBoolean(false),
                        item.path("options").isString() ? item.path("options").asString() : null));
            }
        }
        return followups;
    }

    private String serializeFollowups(List<Followup> followups) {
        ArrayNode array = objectMapper.createArrayNode();
        for (Followup followup : followups) {
            ObjectNode node = array.addObject();
            node.put("field", followup.field());
            if (followup.label() != null) {
                node.put("label", followup.label());
            }
            if (followup.why() != null) {
                node.put("why", followup.why());
            }
            if (followup.inputType() != null) {
                node.put("inputType", followup.inputType());
            }
            node.put("required", followup.required());
            if (followup.options() != null) {
                node.put("options", followup.options());
            }
        }
        return array.toString();
    }

    private JsonNode readJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (RuntimeException ex) {
            log.warn("JSON 解析失败（按空处理）：{}", ex.getMessage());
            return null;
        }
    }

    private JsonNode toJsonNode(Object detail) {
        if (detail == null) {
            return null;
        }
        if (detail instanceof JsonNode node) {
            return node;
        }
        return objectMapper.valueToTree(detail);
    }

    private ArrayNode stringsToArray(List<String> values) {
        ArrayNode array = objectMapper.createArrayNode();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static BigDecimal parseQuantity(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.strip());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long parsePositiveLong(String raw, String field, List<FieldErrorItem> errors) {
        if (raw == null || raw.isBlank()) {
            errors.add(new FieldErrorItem(field, raw, field + " 不能为空"));
            return null;
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value <= 0) {
                errors.add(new FieldErrorItem(field, raw, field + " 必须为正整数"));
                return null;
            }
            return value;
        } catch (NumberFormatException ex) {
            errors.add(new FieldErrorItem(field, raw, field + " 必须为数字字符串"));
            return null;
        }
    }

    private static List<String> parseStates(String state) {
        if (state == null || state.isBlank()) {
            return List.of();
        }
        List<String> states = new ArrayList<>();
        for (String part : state.split(",")) {
            String value = part.strip().toUpperCase(Locale.ROOT);
            if (value.isEmpty()) {
                continue;
            }
            if (!STATES.contains(value)) {
                throw new ApiException(ErrorCode.ISSUE_1001, "state 取值非法：" + value,
                        List.of(new FieldErrorItem("state", value, "允许值：" + String.join("/", STATES))));
            }
            states.add(value);
        }
        return List.copyOf(states);
    }

    private static String requireReason(String reason, String action) {
        String text = reason == null ? "" : reason.strip();
        if (text.isEmpty() || text.length() > REASON_MAX) {
            throw new ApiException(ErrorCode.ISSUE_1001, action + "理由必填（≤ " + REASON_MAX + " 字）",
                    List.of(new FieldErrorItem("reason", reason, "必填，1–" + REASON_MAX + " 字")));
        }
        return text;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static long userId(CurrentUser actor) {
        try {
            return Long.parseLong(actor.userId());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static int expectedVersionOf(IssueRow row) {
        return row.version();
    }

    private static String displayPoints(BigDecimal points) {
        return points == null ? "未定" : points.stripTrailingZeros().toPlainString();
    }

    private static OffsetDateTime display(OffsetDateTime time) {
        return time == null ? null : time.withOffsetSameInstant(DISPLAY_OFFSET);
    }

    private static OffsetDateTime parseTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** 规则快照里的条款号（台账 clause_no 展示用）。 */
    private String clauseNoPathOf(IssueRow row) {
        return null; // F3 抽取的 clauseNoPath 预留参数，本期条款挂用由用户/评测侧完成
    }

    /** 档案摘要（与 F1/F2 同口径）。 */
    private String buildProfileSummary(IssueRow row) {
        if (row.profileId() == null) {
            return "";
        }
        return profilePort.findByProjectId(row.projectId())
                .map(IssueAppService::summarize)
                .orElse("");
    }

    private static String summarize(ProfileSnapshot snapshot) {
        return "企业/场站：" + nz(snapshot.companyName()) + "；行业：" + nz(snapshot.industry())
                + "；业态：" + join(snapshot.businessTypes()) + "；设备：" + join(snapshot.equipments())
                + "；岗位：" + join(snapshot.posts());
    }

    private static String join(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        return String.join("、", values.stream().filter(v -> v != null && !v.isBlank())
                .map(String::trim).toList());
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    /** 确认时证据为空 → 待补清单（按槽推导，中文）。 */
    private static List<String> defaultPendingEvidence(Map<String, SlotValue> slots) {
        SlotValue object = slots.get("object");
        SlotValue location = slots.get("location");
        String target = object != null && object.present() ? object.value().strip()
                : location != null && location.present() ? location.value().strip() : "问题现场";
        return List.of(
                "现场照片：" + target + " 的现场情况",
                "检查记录：最近一次检查/维护记录（含日期）",
                "清单编号：涉及的设备/物品台账或清单编号");
    }

    /** 幂等 key：scope:userId:Idempotency-Key（m5-spec §A2）。 */
    private static String idemKey(String key, String scope, long userId) {
        return scope + ":" + userId + ":" + key;
    }

    /** 请求指纹：sha256(方法+路径+规范化 body)。 */
    private static String requestHash(String methodAndPath, String body) {
        String payload = methodAndPath + "\n" + (body == null ? "" : body);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static String severityOf(String ruleLevel) {
        if (ruleLevel == null) {
            return null;
        }
        return switch (ruleLevel) {
            case "SERIOUS" -> "IMPORTANT";
            case "CRITICAL" -> "SEVERE";
            case "GENERAL" -> "GENERAL";
            default -> ruleLevel;
        };
    }
}
