package com.sae.agent.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.ai.api.ChatTurn;
import com.sae.agent.app.ReActConversationAssembler.ExecutedStep;
import com.sae.agent.app.ReActConversationAssembler.HistoryMessage;
import java.util.List;
import org.junit.jupiter.api.Test;

/** ReAct 对话消息组装单测：system、历史、用户问题（带项目提示）、步骤回放、强制收尾提示、观察截断。 */
class ReActConversationAssemblerTest {

    private final ReActConversationAssembler assembler = new ReActConversationAssembler(6);

    @Test
    void basicConversationWithoutHistoryOrSteps() {
        List<ChatTurn> turns = assembler.assemble("系统提示词", List.of(), "机舱灭火器压力表异常怎么办？", null,
                List.of(), false);

        assertThat(turns).hasSize(2);
        assertThat(turns.get(0)).isEqualTo(new ChatTurn("system", "系统提示词"));
        assertThat(turns.get(1).role()).isEqualTo("user");
        assertThat(turns.get(1).content()).isEqualTo("用户问题：机舱灭火器压力表异常怎么办？");
    }

    @Test
    void projectIdIsAppendedToUserQuestion() {
        List<ChatTurn> turns = assembler.assemble("sys", List.of(), "台账扣分合计", "12", List.of(), false);

        assertThat(turns.get(1).content())
                .isEqualTo("用户问题：台账扣分合计（当前项目 ID：12，可传给支持 projectId 的工具）");
    }

    @Test
    void historyIsMappedToLowercaseRolesAndSystemHistoryIsSkipped() {
        List<HistoryMessage> history = List.of(
                new HistoryMessage("USER", "第一问"),
                new HistoryMessage("ASSISTANT", "第一答"),
                new HistoryMessage("SYSTEM", "系统消息不进入历史"),
                new HistoryMessage("USER", "   "),
                new HistoryMessage("ASSISTANT", "第二答"));

        List<ChatTurn> turns = assembler.assemble("sys", history, "本轮问题", null, List.of(), false);

        assertThat(turns).extracting(ChatTurn::role)
                .containsExactly("system", "user", "assistant", "assistant", "user");
        assertThat(turns).extracting(ChatTurn::content)
                .containsExactly("sys", "第一问", "第一答", "第二答", "用户问题：本轮问题");
    }

    @Test
    void stepsAreReplayedAsAssistantDecisionAndUserObservation() {
        List<ExecutedStep> steps = List.of(
                new ExecutedStep("kb_search", "{\"action\":\"tool_call\",\"tool\":\"kb_search\"}",
                        "{\"aiStatus\":\"GENERATED_DRAFT\",\"items\":[{\"clauseId\":\"5\"}]}"),
                new ExecutedStep("clause_interpret", "{\"action\":\"tool_call\",\"tool\":\"clause_interpret\"}",
                        "{\"aiStatus\":\"GENERATED_DRAFT\",\"applicableScope\":\"适用于风机\"}"));

        List<ChatTurn> turns = assembler.assemble("sys", List.of(), "解读 SYN-LXFD-04-001", "3", steps, false);

        assertThat(turns).hasSize(2 + 4);
        assertThat(turns.get(2)).isEqualTo(new ChatTurn("assistant", "{\"action\":\"tool_call\",\"tool\":\"kb_search\"}"));
        assertThat(turns.get(3)).isEqualTo(new ChatTurn("user",
                "观察(第1步 kb_search): {\"aiStatus\":\"GENERATED_DRAFT\",\"items\":[{\"clauseId\":\"5\"}]}"));
        assertThat(turns.get(4)).isEqualTo(
                new ChatTurn("assistant", "{\"action\":\"tool_call\",\"tool\":\"clause_interpret\"}"));
        assertThat(turns.get(5).content()).startsWith("观察(第2步 clause_interpret): ")
                .contains("\"applicableScope\":\"适用于风机\"");
        assertThat(turns.get(0)).isEqualTo(new ChatTurn("system", "sys"));
        assertThat(turns.get(1).content()).contains("用户问题：解读 SYN-LXFD-04-001")
                .contains("当前项目 ID：3");
    }

    @Test
    void longObservationIsTruncatedTo4000Chars() {
        String longObservation = "{\"data\":\"" + "x".repeat(5000) + "\"}";

        List<ChatTurn> turns = assembler.assemble("sys", List.of(), "问题", null,
                List.of(new ExecutedStep("kb_search", "{\"action\":\"tool_call\",\"tool\":\"kb_search\"}",
                        longObservation)), false);

        String observationContent = turns.get(3).content();
        String prefix = "观察(第1步 kb_search): ";
        assertThat(observationContent).startsWith(prefix);
        assertThat(observationContent.substring(prefix.length())).hasSize(4000);
    }

    @Test
    void forceFinalAppendsSystemNoticeWithMaxSteps() {
        List<ChatTurn> turns = assembler.assemble("sys", List.of(), "多步测试", null,
                List.of(new ExecutedStep("kb_search", "{\"action\":\"tool_call\",\"tool\":\"kb_search\"}", "{}")),
                true);

        ChatTurn last = turns.get(turns.size() - 1);
        assertThat(last.role()).isEqualTo("user");
        assertThat(last.content())
                .isEqualTo("系统提示：已达最大工具调用次数（6），请立即基于以上观察输出 final 决策，不要再调用工具。");
        assertThat(turns).hasSize(1 + 1 + 2 + 1);
    }

    @Test
    void blankDecisionOrObservationFallsBackToValidNonBlankContent() {
        List<ChatTurn> turns = assembler.assemble("sys", List.of(), "问题", null,
                List.of(new ExecutedStep("kb_search", "   ", "   ")), false);

        assertThat(turns.get(2).content()).isNotBlank();
        assertThat(turns.get(3).content()).isEqualTo("观察(第1步 kb_search): {}");
    }

    @Test
    void maxStepsIsHonouredInForceFinalNotice() {
        ReActConversationAssembler oneStep = new ReActConversationAssembler(1);
        List<ChatTurn> turns = oneStep.assemble("sys", List.of(), "q", null, List.of(), true);
        assertThat(turns.get(turns.size() - 1).content()).contains("（1）");
    }
}
