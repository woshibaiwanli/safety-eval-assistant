package com.sae.kb.api.dto;

/**
 * 新建标准题录请求。日期用字符串接收（服务层手工解析并抛 KB_1004 fieldErrors，避免 JSON 反序列化直接 400 SYS_1002）。
 */
public record CreateDocumentRequest(
        String name,
        String standardNo,
        String issuingBody,
        String publishDate,
        String effectiveDate,
        String standardLevel,
        String industryCode,
        String scope,
        String sourceUrl,
        String sourceType) {
}
