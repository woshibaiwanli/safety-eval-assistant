package com.sae.kb.api.dto;

/** 新建草稿版本请求（basedOnVersionId 为数字字符串，可空；effectiveDate 缺省取题录实施日期）。 */
public record CreateVersionRequest(String versionLabel, String basedOnVersionId, String effectiveDate) {
}
