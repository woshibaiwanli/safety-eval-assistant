package com.sae.agent.domain;

/**
 * Agent 运行状态（与 agent_run.state 的 CHECK 约束一致）。
 *
 * <p>合法流转：PENDING → RUNNING → SUCCEEDED / FAILED / CANCELLED / MAX_STEPS；
 * 后四者为终态，终态不可再变更。</p>
 */
public enum AgentRunState {

    /** 已入队，等待执行线程领取。 */
    PENDING,
    /** 正在执行 ReAct 循环。 */
    RUNNING,
    /** 已产出最终答复。 */
    SUCCEEDED,
    /** 执行失败（模型失败 / 协议不合法 / 队列已满 / 服务重启中断 / 内部错误）。 */
    FAILED,
    /** 用户取消（在每次模型调用前生效）。 */
    CANCELLED,
    /** 达到最大工具调用次数后仍未能收尾。 */
    MAX_STEPS;

    /** 是否终态（终态不可再变更，也不可取消）。 */
    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED || this == MAX_STEPS;
    }
}
