package com.sae.agent.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Agent 运行状态机单测：终态判断、合法/非法流转、取消资格。 */
class AgentStateMachineTest {

    @Test
    void terminalStates() {
        assertThat(AgentRunState.PENDING.isTerminal()).isFalse();
        assertThat(AgentRunState.RUNNING.isTerminal()).isFalse();
        assertThat(AgentRunState.SUCCEEDED.isTerminal()).isTrue();
        assertThat(AgentRunState.FAILED.isTerminal()).isTrue();
        assertThat(AgentRunState.CANCELLED.isTerminal()).isTrue();
        assertThat(AgentRunState.MAX_STEPS.isTerminal()).isTrue();
    }

    @Test
    void onlyPendingAndRunningCanBeCancelled() {
        assertThat(AgentStateMachine.canCancel(AgentRunState.PENDING)).isTrue();
        assertThat(AgentStateMachine.canCancel(AgentRunState.RUNNING)).isTrue();
        assertThat(AgentStateMachine.canCancel(AgentRunState.SUCCEEDED)).isFalse();
        assertThat(AgentStateMachine.canCancel(AgentRunState.FAILED)).isFalse();
        assertThat(AgentStateMachine.canCancel(AgentRunState.CANCELLED)).isFalse();
        assertThat(AgentStateMachine.canCancel(AgentRunState.MAX_STEPS)).isFalse();
        assertThat(AgentStateMachine.canCancel(null)).isFalse();
    }

    @Test
    void pendingCanOnlyMoveToRunning() {
        assertThat(AgentStateMachine.canTransition(AgentRunState.PENDING, AgentRunState.RUNNING)).isTrue();
        for (AgentRunState to : AgentRunState.values()) {
            if (to != AgentRunState.RUNNING) {
                assertThat(AgentStateMachine.canTransition(AgentRunState.PENDING, to)).isFalse();
            }
        }
    }

    @Test
    void runningCanMoveToAllFourTerminalStates() {
        for (AgentRunState to : new AgentRunState[] {AgentRunState.SUCCEEDED, AgentRunState.FAILED,
                AgentRunState.CANCELLED, AgentRunState.MAX_STEPS}) {
            assertThat(AgentStateMachine.canTransition(AgentRunState.RUNNING, to)).isTrue();
        }
        assertThat(AgentStateMachine.canTransition(AgentRunState.RUNNING, AgentRunState.PENDING)).isFalse();
        assertThat(AgentStateMachine.canTransition(AgentRunState.RUNNING, AgentRunState.RUNNING)).isFalse();
    }

    @Test
    void terminalStatesCannotChange() {
        for (AgentRunState from : new AgentRunState[] {AgentRunState.SUCCEEDED, AgentRunState.FAILED,
                AgentRunState.CANCELLED, AgentRunState.MAX_STEPS}) {
            assertThat(AgentStateMachine.isTerminal(from)).isTrue();
            for (AgentRunState to : AgentRunState.values()) {
                assertThat(AgentStateMachine.canTransition(from, to)).isFalse();
            }
        }
        assertThat(AgentStateMachine.canTransition(null, AgentRunState.RUNNING)).isFalse();
        assertThat(AgentStateMachine.canTransition(AgentRunState.PENDING, null)).isFalse();
    }

    @Test
    void transitionReturnsTargetOrThrowsChineseMessage() {
        assertThat(AgentStateMachine.transition(AgentRunState.PENDING, AgentRunState.RUNNING))
                .isEqualTo(AgentRunState.RUNNING);
        assertThat(AgentStateMachine.transition(AgentRunState.RUNNING, AgentRunState.FAILED))
                .isEqualTo(AgentRunState.FAILED);
        assertThatThrownBy(() -> AgentStateMachine.transition(AgentRunState.SUCCEEDED, AgentRunState.FAILED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("非法的 Agent 运行状态流转")
                .hasMessageContaining("终态不可变更");
        assertThatThrownBy(() -> AgentStateMachine.transition(AgentRunState.PENDING, AgentRunState.SUCCEEDED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PENDING → SUCCEEDED");
    }
}
