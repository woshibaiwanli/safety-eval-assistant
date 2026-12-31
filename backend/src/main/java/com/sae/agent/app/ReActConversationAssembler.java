package com.sae.agent.app;

import com.sae.ai.api.ChatTurn;
import com.sae.agent.infra.AgentProperties;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * ReAct 对话消息组装（纯函数：相同输入 → 相同消息列表，便于单测）。
 *
 * <p>输出顺序（与 ai 模块 StubAgentChatPolicy / 真实模型的输入约定一致）：</p>
 * <ol>
 *   <li>{@code system}：系统提示词（协议 + 工具目录 + 步数限制）；</li>
 *   <li>历史消息（调用方已截取最近 N 条，且已排除本轮输入）；USER→user / ASSISTANT→assistant；</li>
 *   <li>{@code user}：{@code 用户问题：<currentInput>}（带项目时追加当前项目 ID 提示）；</li>
 *   <li>每个已执行工具步骤两条：{@code assistant} = 该步模型原始决策 JSON；
 *       {@code user} = {@code 观察(第N步 <tool>): <observationJson 截 4000 字>}；</li>
 *   <li>{@code forceFinal=true} 时追加一条 user 系统提示，要求立即输出 final。</li>
 * </ol>
 */
@Component
public class ReActConversationAssembler {

    /** 观察 JSON 进入消息的最大长度（超出截断；工具结果本身已按 6000 字截断）。 */
    static final int OBSERVATION_MAX_CHARS = 4000;
    static final String USER_QUESTION_PREFIX = "用户问题：";
    static final String OBSERVATION_PREFIX = "观察(第";

    private final int maxSteps;

    @Autowired
    public ReActConversationAssembler(AgentProperties properties) {
        this(properties.maxSteps());
    }

    /** 单测构造：显式指定最大工具调用次数。 */
    public ReActConversationAssembler(int maxSteps) {
        if (maxSteps <= 0) {
            throw new IllegalArgumentException("maxSteps 必须大于 0");
        }
        this.maxSteps = maxSteps;
    }

    /** 历史消息（角色取 agent_message.role：USER / ASSISTANT）。 */
    public record HistoryMessage(String role, String content) {
    }

    /**
     * 已执行的一步工具调用。
     *
     * @param tool           工具名
     * @param decisionJson   该步模型原始决策 JSON（作为 assistant 消息回放）
     * @param observationJson 工具观察 JSON（作为 user 观察消息）
     */
    public record ExecutedStep(String tool, String decisionJson, String observationJson) {
    }

    /**
     * 组装一次模型调用的消息列表。
     *
     * @param systemPrompt 系统提示词
     * @param history      历史消息（不含本轮输入；按时间升序）
     * @param currentInput 本轮用户问题（已去空白）
     * @param projectId    当前项目 id（可空）
     * @param steps        本轮已执行的工具步骤（按执行顺序）
     * @param forceFinal   是否已达最大工具调用次数（强制收尾）
     */
    public List<ChatTurn> assemble(String systemPrompt, List<HistoryMessage> history, String currentInput,
                                   String projectId, List<ExecutedStep> steps, boolean forceFinal) {
        List<ChatTurn> turns = new ArrayList<>();
        turns.add(new ChatTurn("system", nonBlank(systemPrompt, "（系统提示词为空）")));

        if (history != null) {
            for (HistoryMessage message : history) {
                if (message == null || message.content() == null || message.content().isBlank()) {
                    continue;
                }
                if ("USER".equalsIgnoreCase(message.role())) {
                    turns.add(new ChatTurn("user", message.content().strip()));
                } else if ("ASSISTANT".equalsIgnoreCase(message.role())) {
                    turns.add(new ChatTurn("assistant", message.content().strip()));
                }
                // SYSTEM 或未知角色不进入对话历史
            }
        }

        String question = currentInput == null ? "" : currentInput.strip();
        StringBuilder user = new StringBuilder(USER_QUESTION_PREFIX).append(question);
        if (projectId != null && !projectId.isBlank()) {
            user.append("（当前项目 ID：").append(projectId.strip()).append("，可传给支持 projectId 的工具）");
        }
        turns.add(new ChatTurn("user", nonBlank(user.toString(), USER_QUESTION_PREFIX)));

        if (steps != null) {
            int seq = 0;
            for (ExecutedStep step : steps) {
                if (step == null) {
                    continue;
                }
                seq++;
                String tool = step.tool() == null || step.tool().isBlank() ? "unknown" : step.tool().strip();
                String decision = nonBlank(step.decisionJson(), "{\"action\":\"tool_call\",\"tool\":\"" + tool + "\"}");
                String observation = clip(step.observationJson(), OBSERVATION_MAX_CHARS);
                turns.add(new ChatTurn("assistant", decision));
                turns.add(new ChatTurn("user", OBSERVATION_PREFIX + seq + "步 " + tool + "): "
                        + nonBlank(observation, "{}")));
            }
        }

        if (forceFinal) {
            turns.add(new ChatTurn("user", "系统提示：已达最大工具调用次数（" + maxSteps
                    + "），请立即基于以上观察输出 final 决策，不要再调用工具。"));
        }
        return turns;
    }

    private static String clip(String value, int maxChars) {
        if (value == null) {
            return "";
        }
        String stripped = value.strip();
        return stripped.length() <= maxChars ? stripped : stripped.substring(0, maxChars);
    }

    private static String nonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
