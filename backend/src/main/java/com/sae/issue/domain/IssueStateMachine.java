package com.sae.issue.domain;

import java.util.Set;

/**
 * 问题单状态机（纯 Java，m5-spec §B1）：
 * DRAFT →(extract/supplement/PATCH)→ PENDING_FACTS/AI_GENERATED →(submit-review)→ PENDING_REVIEW
 * →(confirm)→ CONFIRMED →(void)→ VOIDED；PENDING_REVIEW →(reject)→ REJECTED（终态，可 copy 复用）。
 *
 * <p>应用层先调 {@link #check(String, Action)}：合法返回描述文案，不合法抛 {@link IllegalStateException}
 * （message 为中文，应用层原样作为 409 SAE-ISSUE-2002 的 detail）。</p>
 */
public final class IssueStateMachine {

    private IssueStateMachine() {
    }

    /** 状态动作（端点 → 状态机动作）。 */
    public enum Action {
        EXTRACT("抽取"),
        SUPPLEMENT("追问补充"),
        PATCH("编辑"),
        SCORE_MANUAL("人工核定扣分"),
        SUBMIT_REVIEW("提交复核"),
        CONFIRM("确认入台账"),
        REJECT("驳回"),
        VOID("作废"),
        COPY("复制为新草稿"),
        ADD_EVIDENCE("后补证据");

        private final String label;

        Action(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final Set<String> EDITABLE = Set.of("DRAFT", "PENDING_FACTS", "AI_GENERATED");
    private static final Set<String> SCOREABLE = Set.of("DRAFT", "PENDING_FACTS", "AI_GENERATED",
            "PENDING_REVIEW", "CONFIRMED");
    private static final Set<String> COPYABLE = Set.of("CONFIRMED", "REJECTED");

    /**
     * 校验当前状态是否允许该动作；允许返回"允许"描述（应用层仅用于日志），不允许抛 IllegalStateException。
     */
    public static String check(String state, Action action) {
        String s = state == null ? "" : state;
        boolean ok = switch (action) {
            case EXTRACT -> "DRAFT".equals(s) || "PENDING_FACTS".equals(s);
            case SUPPLEMENT, PATCH, SUBMIT_REVIEW -> EDITABLE.contains(s);
            case SCORE_MANUAL -> SCOREABLE.contains(s);
            case CONFIRM, REJECT -> "PENDING_REVIEW".equals(s);
            case VOID -> "CONFIRMED".equals(s);
            case COPY -> COPYABLE.contains(s);
            case ADD_EVIDENCE -> !"VOIDED".equals(s);
        };
        if (!ok) {
            throw new IllegalStateException("问题单当前状态不允许" + action.label()
                    + "：当前状态 " + s + "，" + allowedText(action));
        }
        return "允许" + action.label();
    }

    private static String allowedText(Action action) {
        return switch (action) {
            case EXTRACT -> "仅 DRAFT/PENDING_FACTS 可抽取";
            case SUPPLEMENT, PATCH -> "仅 DRAFT/PENDING_FACTS/AI_GENERATED 可编辑";
            case SCORE_MANUAL -> "仅未复核/复核中/已确认状态可核定扣分";
            case SUBMIT_REVIEW -> "仅 DRAFT/PENDING_FACTS/AI_GENERATED 可提交复核";
            case CONFIRM -> "仅 PENDING_REVIEW 可确认";
            case REJECT -> "仅 PENDING_REVIEW 可驳回";
            case VOID -> "仅 CONFIRMED 可作废";
            case COPY -> "仅 CONFIRMED/REJECTED 可复制";
            case ADD_EVIDENCE -> "已作废问题单不可后补证据";
        };
    }
}
