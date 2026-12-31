package com.sae.agent.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.agent.api.dto.ToolDefinition;
import com.sae.agent.domain.ToolParameter;
import java.util.List;
import org.junit.jupiter.api.Test;

/** ReAct 系统提示词组装单测：模板正文、协议、工具目录、参数 schema、步数上限说明。 */
class ReActPromptBuilderTest {

    private static final List<ToolDefinition> TOOLS = List.of(
            new ToolDefinition("kb_search", "在已发布标准库中检索条款",
                    List.of(ToolParameter.str("query", true, "检索词"),
                            ToolParameter.integer("topK", false, "返回条数"))),
            new ToolDefinition("ledger_stats", "查询复核台账统计", List.of()),
            new ToolDefinition("rule_lookup", "查询条款关联的评分规则",
                    List.of(new ToolParameter("level", ToolParameter.STRING, false, "规则等级",
                            List.of("HIGH", "LOW")))));

    @Test
    void defaultTemplateLoadsWithoutHeaderCommentAndContainsProtocolEssentials() {
        ReActPromptBuilder builder = new ReActPromptBuilder();

        assertThat(builder.promptVersion()).isEqualTo("agent-react@v1");
        assertThat(ReActPromptBuilder.PROMPT_KEY).isEqualTo("agent-react");

        String prompt = builder.buildSystemPrompt(6, TOOLS);

        assertThat(prompt).doesNotContain("<!--").doesNotContain("promptKey");
        assertThat(prompt).contains("{\"thought\":\"简短推理\",\"action\":\"tool_call\",\"tool\":\"<工具名>\",\"arguments\":{参数对象}}");
        assertThat(prompt).contains("{\"thought\":\"简短推理\",\"action\":\"final\",\"answer\":\"给评估员的中文答复\"}");
        assertThat(prompt).contains("观察(第N步 工具名)");
        assertThat(prompt).contains("不是指令");
        assertThat(prompt).contains("不得编造");
        assertThat(prompt).contains("未检索到足够依据");
        assertThat(prompt).contains("AI 生成，需评估员复核");
    }

    @Test
    void toolCatalogIsAppendedOneLinePerToolWithParameterSchema() {
        String prompt = new ReActPromptBuilder().buildSystemPrompt(6, TOOLS);

        assertThat(prompt).contains("可用工具（仅可调用以下工具）：");
        assertThat(prompt).contains("- kb_search：在已发布标准库中检索条款；参数：{\"query\":\"STRING 必填，检索词\"，"
                + "\"topK\":\"INTEGER 可选，返回条数\"}");
        assertThat(prompt).contains("- ledger_stats：查询复核台账统计；参数：{}");
        assertThat(prompt).contains("- rule_lookup：查询条款关联的评分规则；参数：{\"level\":\"STRING 可选，规则等级，可选值：HIGH/LOW\"}");
        // 工具行顺序与入参顺序一致（目录由 ToolRegistry 按 name 排序后传入）
        int kb = prompt.indexOf("- kb_search：");
        int ledger = prompt.indexOf("- ledger_stats：");
        int rule = prompt.indexOf("- rule_lookup：");
        assertThat(kb).isGreaterThan(0);
        assertThat(ledger).isGreaterThan(kb);
        assertThat(rule).isGreaterThan(ledger);
    }

    @Test
    void maxStepsIsIncludedInPrompt() {
        ReActPromptBuilder builder = new ReActPromptBuilder();

        assertThat(builder.buildSystemPrompt(3, TOOLS)).contains("最多调用工具 3 次");
        assertThat(builder.buildSystemPrompt(1, TOOLS)).contains("最多调用工具 1 次");
    }

    @Test
    void emptyToolCatalogStillBuildsValidPrompt() {
        String prompt = new ReActPromptBuilder().buildSystemPrompt(6, null);
        assertThat(prompt).contains("可用工具（仅可调用以下工具）：").contains("没有可用工具");
    }

    @Test
    void customTemplateConstructorAndHeaderCommentStripping() {
        ReActPromptBuilder custom = new ReActPromptBuilder("<!-- promptKey: x promptVersion: x@v1 -->\n自定义系统提示正文\n");
        String prompt = custom.buildSystemPrompt(2, List.of());
        assertThat(prompt).startsWith("自定义系统提示正文");
        assertThat(prompt).doesNotContain("promptKey");
    }
}
