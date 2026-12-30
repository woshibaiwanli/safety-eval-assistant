package com.sae.kb.domain;

/** 发布校验涉及的文档元信息（domain 输入记录，不依赖仓储）。 */
public record DocumentMeta(SourceType sourceType, String standardNo) {
}
