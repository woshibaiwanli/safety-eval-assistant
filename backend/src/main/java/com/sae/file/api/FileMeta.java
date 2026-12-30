package com.sae.file.api;

/** 文件内部元数据（跨模块读取用，不含展示用的审计字段）。 */
public record FileMeta(
        long id,
        String originalName,
        String extension,
        String contentType,
        long sizeBytes,
        String sha256,
        FileKind kind,
        Integer pageCount,
        long uploadedBy) {
}
