package com.sae.agent.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一次 ReAct 决策（由模型输出的协议 JSON 解码得到）。
 *
 * @param thought   简短推理（可空）
 * @param action    动作：TOOL_CALL / FINAL（解码阶段不会产出 ERROR）
 * @param tool      action=TOOL_CALL 时的工具名
 * @param arguments action=TOOL_CALL 时的参数（不可变；缺省为空 Map）
 * @param answer    action=FINAL 时的最终答复
 */
public record ReActDecision(String thought, ReActAction action, String tool, Map<String, Object> arguments,
                            String answer) {

    public ReActDecision {
        arguments = arguments == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
    }

    /** 构造一个工具调用决策。 */
    public static ReActDecision toolCall(String thought, String tool, Map<String, Object> arguments) {
        return new ReActDecision(thought, ReActAction.TOOL_CALL, tool, arguments, null);
    }

    /** 构造一个最终答复决策。 */
    public static ReActDecision finalAnswer(String thought, String answer) {
        return new ReActDecision(thought, ReActAction.FINAL, null, Map.of(), answer);
    }
}
