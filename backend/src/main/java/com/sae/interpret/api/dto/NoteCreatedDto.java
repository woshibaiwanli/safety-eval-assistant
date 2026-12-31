package com.sae.interpret.api.dto;

import java.time.OffsetDateTime;

/** 笔记创建成功响应（201；createdAt +08:00）。 */
public record NoteCreatedDto(String noteId, OffsetDateTime createdAt) {
}
