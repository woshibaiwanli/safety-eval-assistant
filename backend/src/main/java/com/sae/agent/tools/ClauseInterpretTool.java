package com.sae.agent.tools;

import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.AgentToolException;
import com.sae.agent.domain.ToolParameter;
import com.sae.ai.api.AiEnvelope;
import com.sae.interpret.api.InterpretPort;
import com.sae.interpret.api.dto.ChecklistItemDto;
import com.sae.interpret.api.dto.CommonIssueDto;
import com.sae.interpret.api.dto.InterpretRequest;
import com.sae.interpret.api.dto.InterpretResponse;
import com.sae.interpret.api.dto.InterpretationDto;
import com.sae.interpret.api.dto.RequirementPointDto;
import com.sae.interpret.api.dto.RoleDto;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 工具 clause_interpret：对指定条款生成结构化解读草案（复用 M4 F2 真实解读能力，以当前登录用户身份执行，写 ai_call_log）。
 *
 * <p>入参：clauseId（必填，纯数字字符串）、projectId（可选，纯数字字符串，用于结合企业档案）、supplement（可选，≤500 字）。
 * 结果：aiStatus / degradeReason（仅降级时）/ genericVersion / applicableScope / requirementPoints（≤6）/
 * checklist（≤6）/ commonIssues（≤6）/ responsibilities（≤4）/ uncertainties（≤6）/ note。</p>
 */
@Component
public class ClauseInterpretTool implements AgentTool {

    static final String NAME = "clause_interpret";
    static final String NOTE = "AI 解读草案，需人工复核";
    private static final int MAX_POINTS = 6;
    private static final int MAX_CHECKLIST = 6;
    private static final int MAX_COMMON_ISSUES = 6;
    private static final int MAX_RESPONSIBILITIES = 4;
    private static final int MAX_UNCERTAINTIES = 6;
    private static final int SUPPLEMENT_MAX = 500;

    private final InterpretPort interpretPort;
    private final ObjectMapper objectMapper;

    public ClauseInterpretTool(InterpretPort interpretPort, ObjectMapper objectMapper) {
        this.interpretPort = interpretPort;
        this.objectMapper = objectMapper;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "对指定条款生成结构化解读草案（适用范围、要求点、核查清单、高频问题、责任建议、待确认事项）。"
                + "clauseId 必须是数字条款 ID（可先用 kb_search 检索获得）；可带 projectId 结合企业档案、带 supplement 补充说明。"
                + "返回 aiStatus、genericVersion、applicableScope、requirementPoints、checklist、commonIssues、"
                + "responsibilities、uncertainties；降级时含 degradeReason 且解读内容为空。";
    }

    @Override
    public List<ToolParameter> parameters() {
        return List.of(
                ToolParameter.str("clauseId", true, "条款 ID（纯数字字符串，可由 kb_search 的 items[0].clauseId 获得）"),
                ToolParameter.str("projectId", false, "项目 ID（纯数字字符串，可选，用于结合企业档案）"),
                ToolParameter.str("supplement", false, "补充说明（可选，≤500 字）"));
    }

    @Override
    public Object execute(Map<String, Object> arguments) {
        String clauseId = requireNumeric(arguments.get("clauseId"), "clauseId");
        String projectId = optionalNumeric(arguments.get("projectId"), "projectId");
        String supplement = arguments.get("supplement") instanceof String text ? text.strip() : null;
        if (supplement != null && supplement.length() > SUPPLEMENT_MAX) {
            throw new AgentToolException("参数 supplement 长度不能超过 500 个字符");
        }

        InterpretResponse response = interpretPort.interpret(new InterpretRequest(clauseId, projectId, supplement));
        if (response == null) {
            throw new AgentToolException("条款解读未返回结果");
        }

        AiEnvelope ai = response.ai();
        String aiStatus = ai == null || ai.aiStatus() == null ? "NOT_GENERATED" : ai.aiStatus().name();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("aiStatus", aiStatus);
        if (ai != null && ai.degradeReason() != null && !ai.degradeReason().isBlank()) {
            result.put("degradeReason", ai.degradeReason());
        }
        result.put("genericVersion", response.genericVersion());

        InterpretationDto interpretation = response.interpretation();
        result.put("applicableScope", interpretation == null ? null : ToolResultBudget.clip(interpretation.applicableScope(), 160));

        List<Map<String, Object>> points = new ArrayList<>();
        if (interpretation != null && interpretation.requirementPoints() != null) {
            for (RequirementPointDto point : interpretation.requirementPoints()) {
                if (point == null || points.size() >= MAX_POINTS) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("text", ToolResultBudget.clip(point.text(), 100));
                row.put("sourceLabel", ToolResultBudget.clip(point.sourceLabel(), 20));
                row.put("quote", ToolResultBudget.clip(point.quote(), 80));
                points.add(row);
            }
        }
        result.put("requirementPoints", points);

        List<Map<String, Object>> checklist = new ArrayList<>();
        if (interpretation != null && interpretation.checklist() != null) {
            for (ChecklistItemDto item : interpretation.checklist()) {
                if (item == null || checklist.size() >= MAX_CHECKLIST) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("type", ToolResultBudget.clip(item.type(), 20));
                row.put("object", ToolResultBudget.clip(item.object(), 40));
                row.put("action", ToolResultBudget.clip(item.action(), 60));
                row.put("evidence", ToolResultBudget.clip(item.evidence(), 60));
                checklist.add(row);
            }
        }
        result.put("checklist", checklist);

        List<Map<String, Object>> commonIssues = new ArrayList<>();
        if (interpretation != null && interpretation.commonIssues() != null) {
            for (CommonIssueDto issue : interpretation.commonIssues()) {
                if (issue == null || commonIssues.size() >= MAX_COMMON_ISSUES) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("text", ToolResultBudget.clip(issue.text(), 80));
                row.put("source", ToolResultBudget.clip(issue.source(), 20));
                row.put("ruleCode", ToolResultBudget.clip(issue.ruleCode(), 30));
                commonIssues.add(row);
            }
        }
        result.put("commonIssues", commonIssues);

        List<Map<String, Object>> responsibilities = new ArrayList<>();
        if (interpretation != null && interpretation.responsibilities() != null) {
            for (RoleDto role : interpretation.responsibilities()) {
                if (role == null || responsibilities.size() >= MAX_RESPONSIBILITIES) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("role", ToolResultBudget.clip(role.role(), 20));
                row.put("reason", ToolResultBudget.clip(role.reason(), 60));
                responsibilities.add(row);
            }
        }
        result.put("responsibilities", responsibilities);

        List<String> uncertainties = new ArrayList<>();
        if (interpretation != null && interpretation.uncertainties() != null) {
            for (String item : interpretation.uncertainties()) {
                if (uncertainties.size() >= MAX_UNCERTAINTIES) {
                    break;
                }
                if (item != null && !item.isBlank()) {
                    uncertainties.add(ToolResultBudget.clip(item, 80));
                }
            }
        }
        result.put("uncertainties", uncertainties);
        result.put("note", NOTE);

        // 保证拼进 ReAct 观察消息（截断 4000 字）后仍是完整合法 JSON
        ToolResultBudget.fit(result, List.of(points, checklist, commonIssues, responsibilities),
                objectMapper, ToolResultBudget.DEFAULT_BUDGET);
        return result;
    }

    private static String requireNumeric(Object raw, String name) {
        if (!(raw instanceof String text) || text.isBlank()) {
            throw new AgentToolException("参数 " + name + " 不能为空");
        }
        String value = text.strip();
        if (!value.matches("\\d{1,18}") || Long.parseLong(value) <= 0) {
            throw new AgentToolException("参数 " + name + " 必须为正整数（数字字符串）");
        }
        return value;
    }

    private static String optionalNumeric(Object raw, String name) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String text)) {
            throw new AgentToolException("参数 " + name + " 必须为正整数（数字字符串）");
        }
        String value = text.strip();
        if (value.isEmpty()) {
            return null;
        }
        if (!value.matches("\\d{1,18}") || Long.parseLong(value) <= 0) {
            throw new AgentToolException("参数 " + name + " 必须为正整数（数字字符串）");
        }
        return value;
    }
}
