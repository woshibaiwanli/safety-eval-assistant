package com.sae.kb.api.dto;

/** 条款合并请求：nextClauseId 为下一条条款（必须相邻）；separator 缺省为换行 "\n"（可空串，≤10 字符）。 */
public record MergeClauseRequest(String nextClauseId, String separator) {
}
