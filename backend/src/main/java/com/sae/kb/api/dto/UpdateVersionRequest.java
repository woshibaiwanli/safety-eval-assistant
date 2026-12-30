package com.sae.kb.api.dto;

/** 修改草稿版本信息请求：字段为 null 表示不改；note 存入 published_note 作为发布备注草稿。 */
public record UpdateVersionRequest(String reviewerName, String reviewerDate, String effectiveDate, String note) {
}
