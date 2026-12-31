package com.sae.agent.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sae.agent.domain.ReActAction;
import com.sae.agent.domain.ReActDecision;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** ReAct 协议解码与严格校验单测。 */
class ReActDecisionCodecTest {

    private final ReActDecisionCodec codec = new ReActDecisionCodec(new ObjectMapper());

    @Test
    void decodesToolCallDecision() {
        ReActDecision decision = codec.decode("{\"thought\":\"先检索条款\",\"action\":\"tool_call\","
                + "\"tool\":\"kb_search\",\"arguments\":{\"query\":\"灭火器检查\",\"topK\":3}}");

        assertThat(decision.action()).isEqualTo(ReActAction.TOOL_CALL);
        assertThat(decision.thought()).isEqualTo("先检索条款");
        assertThat(decision.tool()).isEqualTo("kb_search");
        assertThat(decision.arguments()).containsEntry("query", "灭火器检查").containsEntry("topK", 3);
        assertThat(decision.answer()).isNull();
    }

    @Test
    void missingArgumentsDefaultsToEmptyMapAndMissingThoughtIsNull() {
        ReActDecision decision = codec.decode("{\"action\":\"tool_call\",\"tool\":\"ledger_stats\"}");

        assertThat(decision.action()).isEqualTo(ReActAction.TOOL_CALL);
        assertThat(decision.tool()).isEqualTo("ledger_stats");
        assertThat(decision.arguments()).isEmpty();
        assertThat(decision.thought()).isNull();

        ReActDecision blankThought = codec.decode("{\"thought\":\"   \",\"action\":\"tool_call\",\"tool\":\"x\"}");
        assertThat(blankThought.thought()).isNull();
    }

    @Test
    void decodesFinalDecision() {
        ReActDecision decision = codec.decode("{\"thought\":\"已获得观察\",\"action\":\"final\","
                + "\"answer\":\"  根据已发布标准，最相关条款为 SYN-LXFD-04-001。AI 生成，需评估员复核。  \"}");

        assertThat(decision.action()).isEqualTo(ReActAction.FINAL);
        assertThat(decision.answer()).isEqualTo("根据已发布标准，最相关条款为 SYN-LXFD-04-001。AI 生成，需评估员复核。");
        assertThat(decision.tool()).isNull();
        assertThat(decision.arguments()).isEmpty();
    }

    @Test
    void stripsMarkdownCodeFence() {
        ReActDecision jsonFence = codec.decode("```json\n{\"action\":\"final\",\"answer\":\"答复\"}\n```");
        assertThat(jsonFence.action()).isEqualTo(ReActAction.FINAL);
        assertThat(jsonFence.answer()).isEqualTo("答复");

        ReActDecision plainFence = codec.decode("```\n{\"action\":\"tool_call\",\"tool\":\"kb_search\"}\n```");
        assertThat(plainFence.tool()).isEqualTo("kb_search");

        ReActDecision singleLineFence = codec.decode("```{\"action\":\"final\",\"answer\":\"单行\"}```");
        assertThat(singleLineFence.answer()).isEqualTo("单行");
    }

    @Test
    void actionIsCaseInsensitiveAndTrimmed() {
        ReActDecision decision = codec.decode("{\"action\":\" TOOL_CALL \",\"tool\":\" kb_search \"}");
        assertThat(decision.action()).isEqualTo(ReActAction.TOOL_CALL);
        assertThat(decision.tool()).isEqualTo("kb_search");
    }

    @Test
    void rejectsBlankOrNonJsonContent() {
        assertInvalid(null, "为空");
        assertInvalid("   ", "为空");
        assertInvalid("我觉得应该检索一下条款", "不是合法的 JSON");
        assertInvalid("{\"action\":\"final\",\"answer\":", "不是合法的 JSON");
    }

    @Test
    void rejectsNonObjectJson() {
        assertInvalid("[1,2,3]", "JSON 对象");
        assertInvalid("\"final\"", "JSON 对象");
        assertInvalid("null", "JSON 对象");
        assertInvalid("123", "JSON 对象");
    }

    @Test
    void rejectsMissingOrUnknownAction() {
        assertInvalid("{\"tool\":\"kb_search\"}", "缺少 action");
        assertInvalid("{\"action\":\"search\",\"tool\":\"kb_search\"}", "action 必须是 tool_call 或 final");
        assertInvalid("{\"action\":123}", "action 必须是 tool_call 或 final");
    }

    @Test
    void rejectsToolCallWithoutToolOrWithBadArguments() {
        assertInvalid("{\"action\":\"tool_call\"}", "tool 字段");
        assertInvalid("{\"action\":\"tool_call\",\"tool\":\"   \"}", "tool 字段");
        assertInvalid("{\"action\":\"tool_call\",\"tool\":\"kb_search\",\"arguments\":[1,2]}", "arguments 必须是 JSON 对象");
        assertInvalid("{\"action\":\"tool_call\",\"tool\":\"kb_search\",\"arguments\":\"query=x\"}",
                "arguments 必须是 JSON 对象");
    }

    @Test
    void rejectsFinalWithoutAnswer() {
        assertInvalid("{\"action\":\"final\"}", "answer 字段");
        assertInvalid("{\"action\":\"final\",\"answer\":\"   \"}", "answer 字段");
        assertInvalid("{\"action\":\"final\",\"answer\":{\"a\":1}}", "answer 字段");
    }

    @Test
    void rejectsNonStringThought() {
        assertInvalid("{\"thought\":[\"a\"],\"action\":\"final\",\"answer\":\"x\"}", "thought 必须是字符串");
    }

    @Test
    void nestedArgumentsArePreservedAsMap() {
        ReActDecision decision = codec.decode("{\"action\":\"tool_call\",\"tool\":\"kb_search\","
                + "\"arguments\":{\"query\":\"x\",\"nested\":{\"a\":[1,2]}}}");
        assertThat(decision.arguments()).containsKey("nested");
        assertThat(decision.arguments().get("nested")).isInstanceOf(java.util.Map.class);
    }

    private void assertInvalid(String content, String expectedFragment) {
        InvalidReActOutputException ex = catchThrowableOfType(() -> codec.decode(content),
                InvalidReActOutputException.class);
        assertThat(ex).as("内容应判定为不合法：%s", content).isNotNull();
        assertThat(ex.getMessage()).contains(expectedFragment);
    }
}
