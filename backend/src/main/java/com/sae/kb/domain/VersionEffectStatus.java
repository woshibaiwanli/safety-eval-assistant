package com.sae.kb.domain;

/** 标准版本的效力状态：草稿 / 生效中 / 已废止 / 已被替代（新版本发布时旧当前版本置 SUPERSEDED）。 */
public enum VersionEffectStatus {
    DRAFT,
    EFFECTIVE,
    REPEALED,
    SUPERSEDED
}
