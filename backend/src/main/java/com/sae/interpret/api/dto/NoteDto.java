package com.sae.interpret.api.dto;

import java.time.OffsetDateTime;

/** 笔记列表/详情项（时间 +08:00；id 字段均为字符串；projectId/profileId 等可为空）。 */
public record NoteDto(
        String noteId,
        String projectId,
        String clauseId,
        String standardVersionId,
        String profileId,
        boolean generic,
        String promptVersion,
        String content,
        String createdBy,
        OffsetDateTime createdAt) {
}
