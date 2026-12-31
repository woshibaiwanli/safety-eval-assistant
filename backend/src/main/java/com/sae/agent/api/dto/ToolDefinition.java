package com.sae.agent.api.dto;

import com.sae.agent.domain.ToolParameter;
import java.util.List;

/**
 * 工具定义（GET /api/agent/tools 的 items 元素；按 name 排序）。
 *
 * @param name        工具名（如 kb_search）
 * @param description 用途与返回摘要（中文）
 * @param parameters  参数定义（无参数时为空数组）
 */
public record ToolDefinition(String name, String description, List<ToolParameter> parameters) {

    public ToolDefinition {
        parameters = parameters == null ? List.of() : List.copyOf(parameters);
    }
}
