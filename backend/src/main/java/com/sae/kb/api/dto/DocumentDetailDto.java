package com.sae.kb.api.dto;

import java.util.List;

/** 标准题录详情出参：题录 + 版本列表（按 versionNo 倒序；非 ADMIN 仅已发布版本）。 */
public record DocumentDetailDto(DocumentDto document, List<VersionDto> versions) {
}
