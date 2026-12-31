package com.sae.issue.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** 问题单状态机转移合法性单测（m5-spec §B1 状态流）。 */
class IssueStateMachineTest {

    @Test
    void 主流程转移合法() {
        // DRAFT → extract/supplement/patch/submit
        for (IssueStateMachine.Action action : new IssueStateMachine.Action[]{
                IssueStateMachine.Action.EXTRACT, IssueStateMachine.Action.SUPPLEMENT,
                IssueStateMachine.Action.PATCH, IssueStateMachine.Action.SUBMIT_REVIEW,
                IssueStateMachine.Action.SCORE_MANUAL}) {
            assertThat(IssueStateMachine.check("DRAFT", action)).isNotBlank();
        }
        // PENDING_FACTS / AI_GENERATED 同 EDITABLE
        assertThat(IssueStateMachine.check("PENDING_FACTS", IssueStateMachine.Action.SUPPLEMENT)).isNotBlank();
        assertThat(IssueStateMachine.check("AI_GENERATED", IssueStateMachine.Action.SUBMIT_REVIEW)).isNotBlank();
        // 提交复核后
        assertThat(IssueStateMachine.check("PENDING_REVIEW", IssueStateMachine.Action.CONFIRM)).isNotBlank();
        assertThat(IssueStateMachine.check("PENDING_REVIEW", IssueStateMachine.Action.REJECT)).isNotBlank();
        assertThat(IssueStateMachine.check("PENDING_REVIEW", IssueStateMachine.Action.SCORE_MANUAL)).isNotBlank();
        // 确认后可作废/复制/补证据/调分
        assertThat(IssueStateMachine.check("CONFIRMED", IssueStateMachine.Action.VOID)).isNotBlank();
        assertThat(IssueStateMachine.check("CONFIRMED", IssueStateMachine.Action.COPY)).isNotBlank();
        assertThat(IssueStateMachine.check("CONFIRMED", IssueStateMachine.Action.ADD_EVIDENCE)).isNotBlank();
        // 驳回终态可复制，不可作废
        assertThat(IssueStateMachine.check("REJECTED", IssueStateMachine.Action.COPY)).isNotBlank();
    }

    @Test
    void 非法转移抛中文提示() {
        assertThatThrownBy(() -> IssueStateMachine.check("DRAFT", IssueStateMachine.Action.CONFIRM))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不允许确认入台账").hasMessageContaining("DRAFT");
        assertThatThrownBy(() -> IssueStateMachine.check("CONFIRMED", IssueStateMachine.Action.REJECT))
                .hasMessageContaining("驳回");
        assertThatThrownBy(() -> IssueStateMachine.check("REJECTED", IssueStateMachine.Action.VOID))
                .hasMessageContaining("作废");
        assertThatThrownBy(() -> IssueStateMachine.check("PENDING_REVIEW", IssueStateMachine.Action.EXTRACT))
                .hasMessageContaining("抽取");
        assertThatThrownBy(() -> IssueStateMachine.check("VOIDED", IssueStateMachine.Action.ADD_EVIDENCE))
                .hasMessageContaining("证据");
        assertThatThrownBy(() -> IssueStateMachine.check("PENDING_FACTS", IssueStateMachine.Action.CONFIRM))
                .hasMessageContaining("确认");
    }
}
