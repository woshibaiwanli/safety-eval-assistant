package com.sae.kb.domain;

/** 标准题录生命周期：草稿（未发布）/ 已发布 / 已停用（当前无生效版本）。 */
public enum LifecycleState {
    DRAFT,
    PUBLISHED,
    DISABLED
}
