package com.sae.kb.domain;

/** 源文件解析状态：未解析 / 已排队 / 解析中 / 已解析 / 解析失败。 */
public enum ParseState {
    NOT_PARSED,
    QUEUED,
    PARSING,
    PARSED,
    FAILED
}
