package com.sae.interpret.app;

import com.sae.ai.api.AiAnchor;
import com.sae.ai.api.AiCitation;
import com.sae.ai.api.AiEnvelope;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.AiPurpose;
import com.sae.ai.api.AiStatus;
import com.sae.ai.api.AiSuggestedAction;
import com.sae.ai.api.AiWarning;
import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.api.F2InterpretResult;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.interpret.api.dto.AnchorDto;
import com.sae.interpret.api.dto.ChecklistItemDto;
import com.sae.interpret.api.dto.ClauseDto;
import com.sae.interpret.api.dto.CommonIssueDto;
import com.sae.interpret.api.dto.InterpretLinkedRuleDto;
import com.sae.interpret.api.dto.InterpretRequest;
import com.sae.interpret.api.dto.InterpretResponse;
import com.sae.interpret.api.dto.InterpretationDto;
import com.sae.interpret.api.dto.ProfileDto;
import com.sae.interpret.api.dto.RequirementPointDto;
import com.sae.interpret.api.dto.RoleDto;
import com.sae.interpret.domain.QuoteChecker;
import com.sae.kb.api.KbAnchor;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.kb.api.KbRetrievalPort.InterpretableClause;
import com.sae.project.api.ProfileReadPort;
import com.sae.project.api.ProfileReadPort.ProfileSnapshot;
import com.sae.rule.api.RuleQueryPort;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * F2 条款解读编排（m4-spec §4）：
 *
 * <ol>
 *   <li>严格解析入参（SAE-INT-1001 + fieldErrors）；条款不可解读/项目不存在 → 404 SAE-INT-2001；</li>
 *   <li>projectId 非空 → 读企业档案并拼 profileSummary（≤500 截断）；无档案 → 通用版（genericVersion=true）；</li>
 *   <li>查关联评分规则拼 linkedRulesSummary；</li>
 *   <li>调 {@link AiGateway#interpretF2}（失败不抛）→ 成功则解析 JSON 并用 {@link QuoteChecker} 校验引用
 *       （违规点丢弃，全部 ORIGINAL 被丢弃或解析失败 → 未生成分支）；</li>
 *   <li>生成/未生成分支组装 {@link InterpretResponse}（AI 信封 + 告警去重 + 条款级 citation）。</li>
 * </ol>
 *
 * <p>事务：本服务主流程**不加 @Transactional**——解读可能调外部模型耗时较长，不应持有数据库连接；
 * 笔记写库由 {@link NoteAppService} 单条 INSERT 自动提交。</p>
 */
@Service
public class InterpretAppService {

    private static final Logger log = LoggerFactory.getLogger(InterpretAppService.class);
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    static final String PROMPT_VERSION = "f2-interpret@v1";
    /** profileSummary 截断长度。 */
    static final int PROFILE_SUMMARY_MAX = 500;
    /** supplement 最大长度。 */
    static final int SUPPLEMENT_MAX = 500;
    /** 解读文本统一截断长度。 */
    static final int TEXT_MAX = 200;

    static final String MSG_INJECTION = "输入或输出包含疑似指令注入内容，已按数据处理";
    static final String MSG_CUSTOM_UNVERIFIED = "结果包含未官方核验的自定义标准，仅供参考";
    static final String MSG_DEPRECATED = "该标准版本已非现行有效，解读仅供参考";
    static final String MSG_LOW_CONFIDENCE = "解读置信度较低，请人工核对";
    static final String MSG_GENERIC_VERSION = "未结合企业业态，核查重点为通用版";

    private static final Set<String> CHECKLIST_TYPES = Set.of("DOCUMENT", "SITE", "PERSON");
    private static final Set<String> SOURCE_LABELS = Set.of("ORIGINAL", "INFERENCE");
    private static final Set<String> ISSUE_SOURCES = Set.of("RULE_KB", "AI_INFERENCE");

    private final AiGateway aiGateway;
    private final KbRetrievalPort kbPort;
    private final RuleQueryPort rulePort;
    private final ProfileReadPort profilePort;
    private final CurrentUserProvider currentUserProvider;
    private final ObjectMapper objectMapper;

    public InterpretAppService(AiGateway aiGateway, KbRetrievalPort kbPort, RuleQueryPort rulePort,
                               ProfileReadPort profilePort, CurrentUserProvider currentUserProvider,
                               ObjectMapper objectMapper) {
        this.aiGateway = aiGateway;
        this.kbPort = kbPort;
        this.rulePort = rulePort;
        this.profilePort = profilePort;
        this.currentUserProvider = currentUserProvider;
        this.objectMapper = objectMapper;
    }

    /** POST /api/ai/clause-interpret。 */
    public InterpretResponse interpret(InterpretRequest request) {
        long t0 = System.nanoTime();
        CurrentUser actor = currentUserProvider.requireCurrent();

        // ① 入参严格校验（SAE-INT-1001 + fieldErrors）
        InterpretRequest req = request == null ? new InterpretRequest(null, null, null) : request;
        List<FieldErrorItem> errors = new ArrayList<>();
        String clauseIdRaw = trimmed(req.clauseId());
        if (clauseIdRaw.isEmpty()) {
            errors.add(new FieldErrorItem("clauseId", req.clauseId(), "clauseId 不能为空"));
        }
        Long clauseId = parseLongStrict(clauseIdRaw);
        if (clauseId != null && clauseId <= 0) {
            clauseId = null;
        }
        if (!clauseIdRaw.isEmpty() && clauseId == null) {
            errors.add(new FieldErrorItem("clauseId", req.clauseId(), "clauseId 必须为数字字符串"));
        }
        Long projectId = null;
        String projectIdRaw = trimmed(req.projectId());
        if (!projectIdRaw.isEmpty()) {
            projectId = parseLongStrict(projectIdRaw);
            if (projectId == null || projectId <= 0) {
                errors.add(new FieldErrorItem("projectId", req.projectId(), "projectId 必须为数字字符串"));
                projectId = null;
            }
        }
        String supplement = trimmed(req.supplement());
        if (supplement.length() > SUPPLEMENT_MAX) {
            errors.add(new FieldErrorItem("supplement", req.supplement(),
                    "supplement 去空白后长度不能超过 " + SUPPLEMENT_MAX + " 个字符"));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.INT_1001, "条款解读入参校验失败", errors);
        }

        // ② 条款（不存在/未发布/非现行 → 404「条款不存在或不可解读」）
        InterpretableClause clause = kbPort.clauseForInterpret(clauseId);
        if (clause == null) {
            throw new ApiException(ErrorCode.INT_2001, "条款不存在或不可解读：" + clauseIdRaw);
        }

        // ③ 项目档案（可选）：不存在 → 404；无档案 → 通用版
        ProfileSnapshot snapshot = null;
        if (projectId != null) {
            snapshot = profilePort.findByProjectId(projectId)
                    .orElseThrow(() -> new ApiException(ErrorCode.INT_2001, "项目不存在：" + projectIdRaw));
        }
        String profileSummary = snapshot == null ? "" : truncate(buildProfileSummary(snapshot), PROFILE_SUMMARY_MAX);

        // ④ 关联评分规则摘要（查询失败不阻断解读）
        String linkedRulesSummary = "";
        List<InterpretLinkedRuleDto> linkedRules = new ArrayList<>();
        try {
            List<RuleQueryPort.LinkedRule> rules = rulePort.findLinkedRules(List.of(clauseId));
            List<String> summaries = new ArrayList<>(rules.size());
            for (RuleQueryPort.LinkedRule rule : rules) {
                summaries.add(rule.ruleCode() + " " + rule.title() + "（" + nz(rule.summary()) + "）");
                linkedRules.add(new InterpretLinkedRuleDto(String.valueOf(rule.ruleId()), rule.ruleCode(),
                        "V" + rule.ruleVersion(), rule.title(), rule.level(), rule.summary()));
            }
            linkedRulesSummary = String.join("；", summaries);
        } catch (RuntimeException ex) {
            log.warn("查询条款 {} 的关联规则失败（解读继续，不含规则摘要）：{}", clauseId, ex.getMessage());
        }

        // ⑤ 调 F2 解读（失败不抛）；计时
        F2InterpretCommand command = new F2InterpretCommand(String.valueOf(clauseId), clause.clauseNo(),
                clause.clauseTitle(), clause.standardNo(), clause.standardName(), nz(clause.textContent()),
                profileSummary, linkedRulesSummary, supplement);
        F2InterpretResult result = aiGateway.interpretF2(command);

        // ⑥ 解析 + 引用校验（成功路径）；失败/违规全丢弃 → 未生成分支
        InterpretationDto interpretation = null;
        String degradeReason = result == null || result.degradeReason() == null
                ? "AI_OUTPUT_INVALID" : result.degradeReason();
        if (result != null && result.succeeded() && result.json() != null && !result.json().isBlank()) {
            interpretation = buildInterpretation(result.json(), nz(clause.textContent()));
            if (interpretation == null) {
                degradeReason = result.degradeReason() == null || result.degradeReason().isBlank()
                        ? "AI_OUTPUT_INVALID" : result.degradeReason();
            }
        }

        ClauseDto clauseDto = toClauseDto(clause);
        ProfileDto profileDto = snapshot == null ? null : toProfileDto(projectId, snapshot);
        List<AiWarning> warnings = new ArrayList<>();
        if (result != null && result.warnings() != null) {
            warnings.addAll(result.warnings());
        }
        if (snapshot == null) {
            warnings.add(new AiWarning("GENERIC_VERSION", MSG_GENERIC_VERSION));
        }
        if (clause.isCustomUnverified()) {
            warnings.add(new AiWarning("CUSTOM_UNVERIFIED", MSG_CUSTOM_UNVERIFIED));
        }
        if (!"EFFECTIVE".equals(clause.effectStatus())) {
            warnings.add(new AiWarning("DEPRECATED", MSG_DEPRECATED));
        }

        AiEnvelope ai;
        if (interpretation != null) {
            String confidence = result.confidence() == null || result.confidence().isBlank()
                    ? "MEDIUM" : result.confidence();
            if ("LOW".equals(confidence)) {
                warnings.add(new AiWarning("LOW_CONFIDENCE", MSG_LOW_CONFIDENCE));
            }
            AiCitation citation = new AiCitation(String.valueOf(clause.clauseId()),
                    String.valueOf(clause.standardVersionId()), clause.versionLabel(), clause.standardNo(),
                    clause.clauseNo(), nz(clause.textContent()), toAiAnchors(clause.anchors()),
                    clause.effectStatus(), clause.effectStatus());
            ai = AiEnvelope.of(AiStatus.GENERATED_DRAFT, result.aiCallId(), AiPurpose.F2_INTERPRET.name(),
                    result.promptVersion() == null || result.promptVersion().isBlank()
                            ? PROMPT_VERSION : result.promptVersion(),
                    result.modelId() == null || result.modelId().isBlank()
                            ? aiGateway.chatModelId() : result.modelId(),
                    confidence, List.of(citation), dedupe(warnings), List.of(), false, null,
                    OffsetDateTime.now(DISPLAY_OFFSET));
        } else {
            // 未生成分支：interpretation=null、NOT_GENERATED、degraded=true、RETRY、citations=[]
            warnings.add(new AiWarning("DEGRADED", "条款解读暂不可用（" + degradeReason + "）"));
            ai = AiEnvelope.of(AiStatus.NOT_GENERATED,
                    result == null ? null : result.aiCallId(), AiPurpose.F2_INTERPRET.name(),
                    result == null || result.promptVersion() == null || result.promptVersion().isBlank()
                            ? PROMPT_VERSION : result.promptVersion(),
                    result == null || result.modelId() == null || result.modelId().isBlank()
                            ? aiGateway.chatModelId() : result.modelId(),
                    "LOW", List.of(), dedupe(warnings),
                    List.of(AiSuggestedAction.of("RETRY", "重试生成解读")), true, degradeReason, null);
        }

        int tookMs = (int) Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);
        return new InterpretResponse(clauseDto, profileDto, profileSummary.isEmpty(), interpretation,
                List.copyOf(linkedRules), ai, tookMs);
    }

    // ================================================================== 解读结果解析与引用校验

    /**
     * 解析模型 JSON 并组装 {@link InterpretationDto}：quote 去空白后必须是条款原文归一化子串，
     * 违规点丢弃；sourceLabel 缺省补 ORIGINAL；ORIGINAL 点全部被丢弃或解析失败 → 返回 null（未生成分支）。
     */
    private InterpretationDto buildInterpretation(String json, String clauseText) {
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            log.warn("F2 解读输出解析失败，按未生成处理：{}", ex.getMessage());
            return null;
        }
        if (root == null || !root.isObject()) {
            return null;
        }

        List<RequirementPointDto> points = new ArrayList<>();
        boolean hasOriginal = false;
        JsonNode pointsNode = root.path("requirementPoints");
        if (pointsNode.isArray()) {
            for (JsonNode node : pointsNode) {
                if (node == null || !node.isObject() || !node.path("text").isString()) {
                    continue;
                }
                String label = node.path("sourceLabel").isString()
                        ? node.path("sourceLabel").asString().trim().toUpperCase(Locale.ROOT) : "ORIGINAL";
                if (!SOURCE_LABELS.contains(label)) {
                    label = "ORIGINAL";
                }
                String quote = node.path("quote").isString() ? node.path("quote").asString() : null;
                if (quote != null && !quote.isBlank() && !QuoteChecker.isValid(quote, clauseText)) {
                    // 违规引用：丢弃该点（该点不计）
                    continue;
                }
                String normalizedQuote = quote != null && !quote.isBlank()
                        ? truncate(quote.strip(), TEXT_MAX) : null;
                points.add(RequirementPointDto.of(truncate(node.path("text").asString().strip(), TEXT_MAX),
                        label, normalizedQuote));
                if ("ORIGINAL".equals(label)) {
                    hasOriginal = true;
                }
            }
        }
        if (!hasOriginal) {
            return null;
        }

        List<ChecklistItemDto> checklist = new ArrayList<>();
        JsonNode checklistNode = root.path("checklist");
        if (checklistNode.isArray()) {
            for (JsonNode node : checklistNode) {
                if (node == null || !node.isObject()) {
                    continue;
                }
                String type = node.path("type").isString()
                        ? node.path("type").asString().trim().toUpperCase(Locale.ROOT) : "";
                if (!CHECKLIST_TYPES.contains(type)) {
                    continue;
                }
                checklist.add(new ChecklistItemDto(type, text(node, "object"), text(node, "action"),
                        text(node, "evidence"), text(node, "judgment"), text(node, "sampling")));
            }
        }

        List<CommonIssueDto> commonIssues = new ArrayList<>();
        JsonNode issuesNode = root.path("commonIssues");
        if (issuesNode.isArray()) {
            for (JsonNode node : issuesNode) {
                if (node == null || !node.isObject() || !node.path("text").isString()) {
                    continue;
                }
                String source = node.path("source").isString()
                        ? node.path("source").asString().trim().toUpperCase(Locale.ROOT) : "";
                if (!ISSUE_SOURCES.contains(source)) {
                    continue;
                }
                String ruleCode = node.path("ruleCode").isString() ? node.path("ruleCode").asString() : null;
                commonIssues.add(new CommonIssueDto(truncate(node.path("text").asString().strip(), TEXT_MAX),
                        source, ruleCode == null || ruleCode.isBlank() ? null : truncate(ruleCode, TEXT_MAX)));
            }
        }

        List<RoleDto> responsibilities = new ArrayList<>();
        JsonNode rolesNode = root.path("responsibilities");
        if (rolesNode.isArray()) {
            for (JsonNode node : rolesNode) {
                if (node == null || !node.isObject() || !node.path("role").isString()) {
                    continue;
                }
                responsibilities.add(new RoleDto(truncate(node.path("role").asString().strip(), TEXT_MAX),
                        text(node, "reason")));
            }
        }

        List<String> uncertainties = new ArrayList<>();
        JsonNode uncertaintiesNode = root.path("uncertainties");
        if (uncertaintiesNode.isArray()) {
            for (JsonNode node : uncertaintiesNode) {
                if (node != null && node.isString() && !node.asString().isBlank()) {
                    uncertainties.add(truncate(node.asString().strip(), TEXT_MAX));
                }
            }
        }

        String applicableScope = root.path("applicableScope").isString()
                ? truncate(root.path("applicableScope").asString().strip(), TEXT_MAX) : "";
        return new InterpretationDto(applicableScope, List.copyOf(points), List.copyOf(checklist),
                List.copyOf(commonIssues), List.copyOf(responsibilities), List.copyOf(uncertainties));
    }

    // ================================================================== DTO 组装

    private static ClauseDto toClauseDto(InterpretableClause clause) {
        List<AnchorDto> anchors = new ArrayList<>();
        if (clause.anchors() != null) {
            for (KbAnchor anchor : clause.anchors()) {
                if (anchor != null) {
                    anchors.add(new AnchorDto(anchor.page(), anchor.charStart(), anchor.charEnd(),
                            anchor.clauseNoPath(), anchor.fileId()));
                }
            }
        }
        return new ClauseDto(String.valueOf(clause.clauseId()), clause.clauseNo(), clause.clauseTitle(),
                clause.standardNo(), clause.standardName(), String.valueOf(clause.standardVersionId()),
                clause.versionLabel(), clause.effectStatus(), clause.effectiveDate(),
                clause.publishedAt() == null ? null : clause.publishedAt().withOffsetSameInstant(DISPLAY_OFFSET),
                clause.mandatory(), clause.isCustomUnverified(), nz(clause.textContent()), List.copyOf(anchors));
    }

    private static ProfileDto toProfileDto(Long projectId, ProfileSnapshot snapshot) {
        return new ProfileDto(String.valueOf(projectId), String.valueOf(snapshot.profileId()),
                snapshot.profileVersion(), snapshot.companyName(), snapshot.industry());
    }

    private static List<AiAnchor> toAiAnchors(List<KbAnchor> anchors) {
        if (anchors == null || anchors.isEmpty()) {
            return List.of();
        }
        List<AiAnchor> result = new ArrayList<>(anchors.size());
        for (KbAnchor anchor : anchors) {
            if (anchor != null) {
                result.add(new AiAnchor(anchor.page(), anchor.charStart(), anchor.charEnd(), anchor.clauseNoPath(),
                        anchor.fileId()));
            }
        }
        return List.copyOf(result);
    }

    /** 告警去重：按 code 保留首条。 */
    private static List<AiWarning> dedupe(List<AiWarning> warnings) {
        Map<String, AiWarning> byCode = new LinkedHashMap<>();
        for (AiWarning warning : warnings) {
            if (warning != null && warning.code() != null && !warning.code().isBlank()) {
                byCode.putIfAbsent(warning.code(), warning);
            }
        }
        return List.copyOf(byCode.values());
    }

    /** 档案摘要（m4-spec §4 第 2 步口径）：企业/场站、行业、业态、设备、岗位。 */
    private static String buildProfileSummary(ProfileSnapshot snapshot) {
        String businessTypes = join(snapshot.businessTypes());
        String equipments = join(snapshot.equipments());
        String posts = join(snapshot.posts());
        return "企业/场站：" + nz(snapshot.companyName()) + "；行业：" + nz(snapshot.industry())
                + "；业态：" + businessTypes + "；设备：" + equipments + "；岗位：" + posts;
    }

    private static String join(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "";
        }
        return String.join("、", values.stream().filter(v -> v != null && !v.isBlank()).map(String::trim).toList());
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).isString() ? truncate(node.path(field).asString().strip(), TEXT_MAX) : "";
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    /** 严格十进制整数（可带负号，用于让 -1/abc 走“不存在”分支）；不合法返回 null。 */
    static Long parseLongStrict(String text) {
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
