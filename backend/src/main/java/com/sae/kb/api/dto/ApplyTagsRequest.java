package com.sae.kb.api.dto;

import java.util.List;

/** 批量设置标签请求：domainTags 必填非空；overwrite=false 只更新 domainTags 为空的条款。 */
public record ApplyTagsRequest(List<String> domainTags, String industryCode, Boolean overwrite) {
}
