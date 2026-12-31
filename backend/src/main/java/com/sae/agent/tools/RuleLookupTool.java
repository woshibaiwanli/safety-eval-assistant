package com.sae.agent.tools;

import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.AgentToolException;
import com.sae.agent.domain.ToolParameter;
import com.sae.rule.api.RuleQueryPort;
import com.sae.rule.api.RuleQueryPort.LinkedRule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 工具 rule_lookup：查询条款关联的已发布生效评分规则（复用 RuleQueryPort.findLinkedRules，只读）。
 *
 * <p>只展示规则编码/版本/标题/等级/计分口径摘要，不产出具体分值（分值由规则引擎在问题单/台账中按事实计算）。
 * 入参：clauseId（必填，纯数字字符串）。</p>
 */
@Component
public class RuleLookupTool implements AgentTool {

    static final String NAME = "rule_lookup";
    static final String NOTE_WITH_RULES = "规则仅展示，分值由规则引擎在问题单/台账中计算，本工具不产出分值";
    static final String NOTE_EMPTY = "该条款暂无关联评分规则，不自动给分";

    private final RuleQueryPort ruleQueryPort;

    public RuleLookupTool(RuleQueryPort ruleQueryPort) {
        this.ruleQueryPort = ruleQueryPort;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "查询指定条款关联的已发布生效评分规则（只读展示，不计算分值）。"
                + "clauseId 必须是数字条款 ID（可先用 kb_search 检索获得）。"
                + "返回 rules（ruleCode、ruleVersion、title、level、summary 计分口径摘要），无关联规则时 rules 为空数组。";
    }

    @Override
    public List<ToolParameter> parameters() {
        return List.of(ToolParameter.str("clauseId", true,
                "条款 ID（纯数字字符串，可由 kb_search 的 items[0].clauseId 获得）"));
    }

    @Override
    public Object execute(Map<String, Object> arguments) {
        Object raw = arguments.get("clauseId");
        if (!(raw instanceof String text) || text.isBlank()) {
            throw new AgentToolException("参数 clauseId 不能为空");
        }
        String value = text.strip();
        if (!value.matches("\\d{1,18}") || Long.parseLong(value) <= 0) {
            throw new AgentToolException("参数 clauseId 必须为正整数（数字字符串）");
        }
        long clauseId = Long.parseLong(value);

        List<LinkedRule> linked = ruleQueryPort.findLinkedRules(List.of(clauseId));
        List<Map<String, Object>> rules = new ArrayList<>();
        if (linked != null) {
            for (LinkedRule rule : linked) {
                if (rule == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("ruleCode", rule.ruleCode());
                row.put("ruleVersion", rule.ruleVersion());
                row.put("title", rule.title());
                row.put("level", rule.level());
                row.put("summary", rule.summary());
                rules.add(row);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rules", rules);
        result.put("note", rules.isEmpty() ? NOTE_EMPTY : NOTE_WITH_RULES);
        return result;
    }
}
