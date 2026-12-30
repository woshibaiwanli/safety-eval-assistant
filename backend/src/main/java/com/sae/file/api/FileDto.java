package com.sae.file.api;

import java.time.OffsetDateTime;

/** 文件元数据（接口出参）。fileId 为字符串；时间为带偏移 ISO-8601。 */
public record FileDto(
        String fileId,
        String fileName,
        String contentType,
        String extension,
        long sizeBytes,
        String sha256,
        String kind,
        Integer pageCount,
        String uploadedBy,
        OffsetDateTime createdAt) {
}
