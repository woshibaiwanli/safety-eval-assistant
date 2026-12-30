package com.sae.file.api;

/** 文件二进制内容（下载 / 跨模块读取解析用）。 */
public record FileContent(String fileName, String contentType, long sizeBytes, byte[] bytes) {
}
