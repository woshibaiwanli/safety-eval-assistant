package com.sae.agent.domain;

/**
 * Agent 运行状态机（纯 Java 静态规则，供应用层判定取消/流转是否合法）。
 *
 * <p>合法流转：PENDING → RUNNING → SUCCEEDED / FAILED / CANCELLED / MAX_STEPS；
 * 终态不可变更；仅 PENDING / RUNNING 可取消。</p>
 */
public final class AgentStateMachine {

    private AgentStateMachine() {
    }

    /** 终态判断。 */
    public static boolean isTerminal(AgentRunState state) {
        return state != null && state.isTerminal();
    }

    /** 是否允许取消：仅 PENDING / RUNNING 可取消。 */
    public static boolean canCancel(AgentRunState state) {
        return state == AgentRunState.PENDING || state == AgentRunState.RUNNING;
    }

    /** 是否允许从 from 流转到 to（终态不可变更）。 */
    public static boolean canTransition(AgentRunState from, AgentRunState to) {
        if (from == null || to == null) {
            return false;
        }
        return switch (from) {
            case PENDING -> to == AgentRunState.RUNNING;
            case RUNNING -> to == AgentRunState.SUCCEEDED || to == AgentRunState.FAILED
                    || to == AgentRunState.CANCELLED || to == AgentRunState.MAX_STEPS;
            default -> false;
        };
    }

    /**
     * 校验并返回目标状态；非法流转抛 IllegalStateException（中文原因）。
     */
    public static AgentRunState transition(AgentRunState from, AgentRunState to) {
        if (!canTransition(from, to)) {
            throw new IllegalStateException("非法的 Agent 运行状态流转：" + from + " → " + to
                    + (isTerminal(from) ? "（终态不可变更）" : ""));
        }
        return to;
    }
}
