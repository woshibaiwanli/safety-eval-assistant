package com.sae.kb.api.dto;

/**
 * 修改标准题录请求：字段为 null 表示不改（M2 日期只支持“传值即改”，不支持清空）。
 */
public record UpdateDocumentRequest(
        String name,
        String standardNo,
        String issuingBody,
        String publishDate,
        String effectiveDate,
        String standardLevel,
        String industryCode,
        String scope,
        String sourceUrl) {
}
