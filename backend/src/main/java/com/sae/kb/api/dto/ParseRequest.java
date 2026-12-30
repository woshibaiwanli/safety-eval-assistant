package com.sae.kb.api.dto;

/** 提交解析请求：fileId 为数字字符串（指向已上传的 STANDARD_DOC 文件）。 */
public record ParseRequest(String fileId) {
}
