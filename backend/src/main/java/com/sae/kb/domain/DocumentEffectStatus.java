package com.sae.kb.domain;

/** 标准题录的效力状态（随当前版本发布/停用同步）：未生效 / 生效中 / 已废止 / 已被替代。 */
public enum DocumentEffectStatus {
    NOT_EFFECTIVE,
    EFFECTIVE,
    REPEALED,
    SUPERSEDED
}
