package com.sae.agent.domain;

/** ReAct 步骤动作（与 agent_step.action 的 CHECK 约束一致）。 */
public enum ReActAction {

    /** 调用一个工具。 */
    TOOL_CALL,
    /** 输出最终答复，运行结束。 */
    FINAL,
    /** 错误步骤（模型失败 / 输出不合法 / 超过步数仍请求工具）。 */
    ERROR
}
