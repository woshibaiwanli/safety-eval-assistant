package com.sae.rule.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.rule.api.dto.RuleDto;
import com.sae.rule.domain.Rule;
import com.sae.rule.domain.RuleFieldDiff;
import com.sae.rule.domain.RuleInput;
import com.sae.rule.domain.RuleLevel;
import com.sae.rule.domain.RuleState;
import com.sae.rule.domain.RuleValidator;
import com.sae.rule.domain.StepTier;
import com.sae.rule.infra.RuleRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 评分规则用例（规则 CRUD、发布版本、停用/禁用）。
 *
 * <p>状态机与不变量：</p>
 * <ul>
 *   <li>新建/新版本均为 DRAFT；同一 ruleCode 同时最多一个 DRAFT（已有草稿时再 new-version → 409 SAE-RULE-1003）；</li>
 *   <li>已发布/已停用规则不可原地修改、删除（409 SAE-RULE-1003）；发布后不可改，只能新建版本；</li>
 *   <li>发布：先校验 → 同编码旧 current 置 DISABLED（不改旧行 version/snapshot）→ 本行 PUBLISHED+is_current=true+snapshot+version+1；
 *       并发唯一索引冲突（ukp_scoring_rule_current）转 409 SAE-RULE-2002；</li>
 *   <li>写操作顺序固定：记录不存在 404 RULE_2001 → 状态不允许 409 RULE_1003 → 版本不符 409 RULE_2002(+currentVersion)
 *       → 字段类型/校验失败 400 RULE_1001；</li>
 *   <li>读取：ADMIN 可见全部（可按 state/level 过滤）；其它角色仅可见 state=PUBLISHED AND is_current，其余按 404 处理；</li>
 *   <li>审计与业务同事务写入。</li>
 * </ul>
 */
@Service
public class RuleAppService {

    private final RuleRepository rules;
    private final AuditRecorder audit;
    private final ObjectMapper objectMapper;

    public RuleAppService(RuleRepository rules, AuditRecorder audit, ObjectMapper objectMapper) {
        this.rules = rules;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    // ---------------- 查询 ----------------

    @Transactional(readOnly = true)
    public PageResponse<RuleDto> list(String keyword, String state, String level, Long clauseId,
                                      Integer page, Integer pageSize, CurrentUser actor) {
        PageQuery query = PageQuery.of(page, pageSize);
        boolean admin = isAdmin(actor);
        String stateFilter = null;
        if (admin && state != null && !state.isBlank()) {
            stateFilter = parseState(state).name();
        }
        String levelFilter = null;
        if (level != null && !level.isBlank()) {
            levelFilter = RuleLevel.fromText(level)
                    .orElseThrow(() -> new ApiException(ErrorCode.SYS_1001, "level 取值非法：" + level,
                            List.of(new FieldErrorItem("level", level, "仅允许 GENERAL / SERIOUS / CRITICAL")))
                    ).name();
        }
        // clauseId 过滤（M5 问题单"规则挂用下拉"用）：非正数视为未提供；配合 onlyPublishedCurrent 保证评估员只看到已发布现行规则
        Long clauseIdFilter = clauseId != null && clauseId > 0 ? clauseId : null;
        boolean onlyPublishedCurrent = !admin;
        long total = rules.count(keyword, stateFilter, levelFilter, clauseIdFilter, onlyPublishedCurrent);
        List<RuleDto> items = total == 0
                ? List.of()
                : rules.search(keyword, stateFilter, levelFilter, clauseIdFilter, onlyPublishedCurrent,
                                query.pageSize(), query.offset())
                        .stream().map(RuleDto::from).toList();
        return PageResponse.of(items, query, total);
    }

    @Transactional(readOnly = true)
    public RuleDto get(long id, CurrentUser actor) {
        Rule rule = rules.findById(id).orElseThrow(() -> notFound(id));
        if (!isAdmin(actor) && !isEffective(rule)) {
            throw notFound(id);
        }
        return RuleDto.from(rule);
    }

    // ---------------- 写操作 ----------------

    @Transactional
    public RuleDto create(Map<String, Object> body, CurrentUser actor) {
        long userId = parseUserId(actor);
        RuleRequestParser.Parsed parsed = RuleRequestParser.parseCreate(body);
        if (!parsed.errors().isEmpty()) {
            throw validationFailed(parsed.errors());
        }
        RuleInput input = parsed.input();
        List<FieldErrorItem> errors = RuleValidator.validate(input);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }
        if (rules.existsCode(input.ruleCode())) {
            throw duplicateCode(input.ruleCode());
        }
        Rule created;
        try {
            created = rules.insert(input, 1, userId);
        } catch (DuplicateKeyException ex) {
            throw duplicateCode(input.ruleCode());
        } catch (DataIntegrityViolationException ex) {
            throw integrityError(ex, input);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("ruleCode", created.ruleCode());
        detail.put("ruleVersion", created.ruleVersion());
        detail.put("title", created.title());
        detail.put("level", created.level().name());
        detail.put("calcMode", created.calcMode().name());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RULE_CREATED,
                userId, actor.username(), "RULE", String.valueOf(created.id()),
                "新建规则 " + created.ruleCode() + " v" + created.ruleVersion() + "：" + created.title(), detail));
        return RuleDto.from(created);
    }

    @Transactional
    public RuleDto update(long id, int expectedVersion, Map<String, Object> body, CurrentUser actor) {
        long userId = parseUserId(actor);
        Rule current = rules.findById(id).orElseThrow(() -> notFound(id));
        if (current.state() != RuleState.DRAFT) {
            throw stateConflict("已发布或已停用的规则不可原地修改，请新建版本");
        }
        if (current.version() != expectedVersion) {
            throw conflict(current.version());
        }
        RuleInput before = RuleInput.from(current);
        RuleRequestParser.Parsed parsed = RuleRequestParser.mergePatch(before, body);
        if (!parsed.errors().isEmpty()) {
            throw validationFailed(parsed.errors());
        }
        RuleInput input = parsed.input();
        List<FieldErrorItem> errors = RuleValidator.validate(input);
        if (!errors.isEmpty()) {
            throw validationFailed(errors);
        }

        Optional<Rule> updatedOpt;
        try {
            updatedOpt = rules.updateDraft(id, expectedVersion, input, userId);
        } catch (DataIntegrityViolationException ex) {
            throw integrityError(ex, input);
        }
        if (updatedOpt.isEmpty()) {
            throw reloadAndThrow(id, "修改");
        }
        Rule updated = updatedOpt.get();

        List<RuleFieldDiff.Change> changes = RuleFieldDiff.diff(before, RuleInput.from(updated));
        if (!changes.isEmpty()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("ruleCode", updated.ruleCode());
            detail.put("ruleVersion", updated.ruleVersion());
            List<String> fields = new ArrayList<>();
            for (RuleFieldDiff.Change change : changes) {
                fields.add(change.field());
            }
            detail.put("changedFields", fields);
            audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RULE_UPDATED,
                    userId, actor.username(), "RULE", String.valueOf(id),
                    "修改规则 " + updated.ruleCode() + " v" + updated.ruleVersion() + "：" + String.join("/", fields),
                    detail));
        }
        return RuleDto.from(updated);
    }

    @Transactional
    public void delete(long id, int expectedVersion, CurrentUser actor) {
        long userId = parseUserId(actor);
        Rule current = rules.findById(id).orElseThrow(() -> notFound(id));
        if (current.state() != RuleState.DRAFT) {
            throw stateConflict("已发布或已停用的规则不可删除，请新建版本");
        }
        if (current.version() != expectedVersion) {
            throw conflict(current.version());
        }
        Optional<Rule> deleted = rules.softDelete(id, expectedVersion, userId);
        if (deleted.isEmpty()) {
            throw reloadAndThrow(id, "删除");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("ruleCode", current.ruleCode());
        detail.put("ruleVersion", current.ruleVersion());
        detail.put("title", current.title());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RULE_DELETED,
                userId, actor.username(), "RULE", String.valueOf(id),
                "删除草稿规则 " + current.ruleCode() + " v" + current.ruleVersion(), detail));
    }

    @Transactional
    public RuleDto newVersion(long id, CurrentUser actor) {
        long userId = parseUserId(actor);
        Rule source = rules.findById(id).orElseThrow(() -> notFound(id));
        if (rules.findDraftByCode(source.ruleCode()).isPresent()) {
            throw stateConflict("该规则已有草稿版本，请直接编辑草稿");
        }
        int nextVersion = rules.maxVersion(source.ruleCode()) + 1;
        RuleInput input = RuleInput.from(source);
        Rule created;
        try {
            created = rules.insert(input, nextVersion, userId);
        } catch (DuplicateKeyException ex) {
            throw stateConflict("该规则已有草稿版本，请直接编辑草稿");
        } catch (DataIntegrityViolationException ex) {
            throw integrityError(ex, input);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("ruleCode", source.ruleCode());
        detail.put("basedOnVersion", source.ruleVersion());
        detail.put("ruleVersion", created.ruleVersion());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RULE_VERSION_CREATED,
                userId, actor.username(), "RULE", String.valueOf(created.id()),
                "基于 " + source.ruleCode() + " v" + source.ruleVersion() + " 新建草稿版本 v" + created.ruleVersion(),
                detail));
        return RuleDto.from(created);
    }

    @Transactional
    public RuleDto publish(long id, int expectedVersion, CurrentUser actor) {
        long userId = parseUserId(actor);
        Rule current = rules.findById(id).orElseThrow(() -> notFound(id));
        if (current.state() != RuleState.DRAFT) {
            throw stateConflict("只有草稿规则可以发布，当前状态不允许该操作");
        }
        if (current.version() != expectedVersion) {
            throw conflict(current.version());
        }
        List<FieldErrorItem> errors = RuleValidator.validate(RuleInput.from(current));
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.RULE_1001, "规则字段校验失败，不能发布", errors);
        }
        String snapshot = buildSnapshot(current);
        Rule published;
        try {
            // 同编码旧的“当前生效版本”先让位（不改旧行 version/snapshot），再发布本行
            rules.disableCurrentByCode(current.ruleCode(), userId);
            Optional<Rule> publishedOpt = rules.markPublished(id, expectedVersion, snapshot, userId);
            if (publishedOpt.isEmpty()) {
                throw reloadAndThrow(id, "发布");
            }
            published = publishedOpt.get();
        } catch (DuplicateKeyException ex) {
            throw new ApiException(ErrorCode.RULE_2002, "该规则编码已存在其他已发布的当前版本，请刷新后重试");
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("ruleCode", published.ruleCode());
        detail.put("ruleVersion", published.ruleVersion());
        detail.put("title", published.title());
        detail.put("level", published.level().name());
        detail.put("calcMode", published.calcMode().name());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RULE_PUBLISHED,
                userId, actor.username(), "RULE", String.valueOf(published.id()),
                "发布规则 " + published.ruleCode() + " v" + published.ruleVersion(), detail));
        return RuleDto.from(published);
    }

    @Transactional
    public RuleDto disable(long id, int expectedVersion, CurrentUser actor) {
        long userId = parseUserId(actor);
        Rule current = rules.findById(id).orElseThrow(() -> notFound(id));
        if (!isEffective(current)) {
            throw stateConflict(current.state() == RuleState.DRAFT
                    ? "草稿规则无需停用，仅当前生效的已发布规则可停用"
                    : "只有当前生效的已发布规则可以停用");
        }
        if (current.version() != expectedVersion) {
            throw conflict(current.version());
        }
        Optional<Rule> disabled = rules.disable(id, expectedVersion, userId);
        if (disabled.isEmpty()) {
            throw reloadAndThrow(id, "停用");
        }
        Rule result = disabled.get();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("ruleCode", result.ruleCode());
        detail.put("ruleVersion", result.ruleVersion());
        detail.put("title", result.title());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.RULE_DISABLED,
                userId, actor.username(), "RULE", String.valueOf(id),
                "停用规则 " + result.ruleCode() + " v" + result.ruleVersion(), detail));
        return RuleDto.from(result);
    }

    // ---------------- 内部辅助 ----------------

    /** 更新/删除/发布/停用乐观锁失败后重新读取，按 404 → 1003 → 2002 顺序给出准确错误。 */
    private ApiException reloadAndThrow(long id, String operation) {
        Optional<Rule> latestOpt = rules.findById(id);
        if (latestOpt.isEmpty()) {
            return notFound(id);
        }
        Rule latest = latestOpt.get();
        boolean stateOk = switch (operation) {
            case "修改", "删除", "发布" -> latest.state() == RuleState.DRAFT;
            case "停用" -> isEffective(latest);
            default -> true;
        };
        if (!stateOk) {
            return stateConflict("规则状态已变化，" + operation + "未完成，请刷新后重试");
        }
        return conflict(latest.version());
    }

    private String buildSnapshot(Rule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ruleId", String.valueOf(r.id()));
        m.put("ruleCode", r.ruleCode());
        m.put("ruleVersion", r.ruleVersion());
        m.put("title", r.title());
        m.put("ruleText", r.ruleText());
        m.put("level", r.level().name());
        m.put("issueType", r.issueType());
        m.put("standardVersionId", r.standardVersionId() == null ? null : String.valueOf(r.standardVersionId()));
        m.put("clauseId", r.clauseId() == null ? null : String.valueOf(r.clauseId()));
        m.put("scoringUnit", r.scoringUnit().name());
        m.put("calcMode", r.calcMode().name());
        m.put("unitPoints", r.unitPoints());
        m.put("rangeMin", r.rangeMin());
        m.put("rangeMax", r.rangeMax());
        if (r.stepTiers() == null) {
            m.put("stepTiers", null);
        } else {
            List<Map<String, Object>> tiers = new ArrayList<>();
            for (StepTier tier : r.stepTiers()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("from", tier.from());
                item.put("to", tier.to());
                item.put("points", tier.points());
                tiers.add(item);
            }
            m.put("stepTiers", tiers);
        }
        m.put("maxPoints", r.maxPoints());
        m.put("stackable", r.stackable());
        m.put("effectiveFrom", r.effectiveFrom() == null ? null : r.effectiveFrom().toString());
        m.put("effectiveTo", r.effectiveTo() == null ? null : r.effectiveTo().toString());
        m.put("sourceNote", r.sourceNote());
        return objectMapper.writeValueAsString(m);
    }

    private static RuleState parseState(String raw) {
        try {
            return RuleState.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.SYS_1001, "state 取值非法：" + raw,
                    List.of(new FieldErrorItem("state", raw, "仅允许 DRAFT / PUBLISHED / DISABLED")));
        }
    }

    private static boolean isEffective(Rule rule) {
        return rule.state() == RuleState.PUBLISHED && rule.isCurrent();
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static long parseUserId(CurrentUser actor) {
        return Long.parseLong(actor.userId());
    }

    private static ApiException notFound(long id) {
        return new ApiException(ErrorCode.RULE_2001, "规则不存在：" + id);
    }

    private static ApiException stateConflict(String detail) {
        return new ApiException(ErrorCode.RULE_1003, detail);
    }

    private static ApiException conflict(int currentVersion) {
        return ApiException.conflict(ErrorCode.RULE_2002, "规则已被他人修改，请刷新后重试", currentVersion);
    }

    private static ApiException validationFailed(List<FieldErrorItem> errors) {
        return new ApiException(ErrorCode.RULE_1001, "规则字段校验失败", errors);
    }

    private static ApiException duplicateCode(String code) {
        return new ApiException(ErrorCode.RULE_1001, "规则编码已存在，请新建版本",
                List.of(new FieldErrorItem("ruleCode", code, "规则编码已存在，请新建版本")));
    }

    /** 外键（clause_id / standard_version_id）不存在时转字段错误，不暴露 500。 */
    private static ApiException integrityError(DataIntegrityViolationException ex, RuleInput input) {
        Throwable cause = ex.getMostSpecificCause();
        String message = cause == null ? "" : String.valueOf(cause.getMessage());
        if (message.contains("clause_id")) {
            return new ApiException(ErrorCode.RULE_1001, "规则字段校验失败",
                    List.of(new FieldErrorItem("clauseId", input.clauseId(), "关联的条款不存在")));
        }
        if (message.contains("standard_version_id")) {
            return new ApiException(ErrorCode.RULE_1001, "规则字段校验失败",
                    List.of(new FieldErrorItem("standardVersionId", input.standardVersionId(), "关联的标准版本不存在")));
        }
        throw ex;
    }
}
