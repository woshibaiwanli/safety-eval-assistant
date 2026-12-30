package com.sae.rule.domain;

/**
 * 规则状态机（落库 CHECK：DRAFT/PUBLISHED/DISABLED）。
 *
 * <p>DRAFT → PUBLISHED（is_current=true，同编码旧 current 转 DISABLED）→ DISABLED（被新版本取代或人工停用）。
 * 已发布/已停用规则不可原地修改，要改只能新建版本（新 DRAFT 行）。</p>
 */
public enum RuleState {
    DRAFT,
    PUBLISHED,
    DISABLED
}
