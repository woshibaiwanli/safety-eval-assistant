package com.sae.interpret.api.dto;

import java.util.List;

/** 结构化解读（m4-spec §5；未生成时为 null）。各字符串字段由服务端截断保护（200 字）。 */
public record InterpretationDto(
        String applicableScope,
        List<RequirementPointDto> requirementPoints,
        List<ChecklistItemDto> checklist,
        List<CommonIssueDto> commonIssues,
        List<RoleDto> responsibilities,
        List<String> uncertainties) {
}
