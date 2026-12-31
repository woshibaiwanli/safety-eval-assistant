package com.sae.interpret.api.dto;

/**
 * POST /api/interpret/notes 请求体：projectId/clauseId 为数字字符串；content 去空白后 1..5000；
 * aiCallId 可空（关联最近一次解读调用）；generic/promptVersion 允许显式传（缺省 false / f2-interpret@v1）。
 */
public record NoteCreateRequest(String projectId, String clauseId, String content, String aiCallId,
                                Boolean generic, String promptVersion) {
}
