package com.sae.kb.domain;

/** 条款状态：草稿版本内的 DRAFT；发布后 CURRENT；所属版本被替代/废止后 INVALID（仍保留可追溯）。 */
public enum ClauseStatus {
    DRAFT,
    CURRENT,
    INVALID
}
