package com.sae.agent.api.dto;

import java.util.List;

/** GET /api/agent/tools 响应体：{items:[{name, description, parameters:[…]}]}（按 name 排序）。 */
public record ToolListDto(List<ToolDefinition> items) {

    public ToolListDto {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
