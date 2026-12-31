package com.sae.agent.app;

import com.sae.agent.api.dto.ToolDefinition;
import com.sae.agent.domain.AgentTool;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 工具注册表：收集全部 {@link AgentTool} Spring Bean，启动时校验（name 合法/唯一、description 非空），
 * 按 name 排序对外提供目录与查找。
 */
@Component
public class ToolRegistry {

    /** 工具名规则：小写字母开头，后接小写字母/数字/下划线，总长 2–41。 */
    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{1,40}$");

    private final Map<String, AgentTool> toolsByName;

    public ToolRegistry(List<AgentTool> tools) {
        List<AgentTool> beans = tools == null ? List.of() : tools;
        Map<String, AgentTool> sorted = new TreeMap<>();
        for (AgentTool tool : beans) {
            if (tool == null) {
                throw new IllegalStateException("Agent 工具注册失败：存在 null 工具 Bean");
            }
            String name = tool.name();
            if (name == null || !NAME_PATTERN.matcher(name).matches()) {
                throw new IllegalStateException("Agent 工具名称不合法：" + name
                        + "（必须匹配 ^[a-z][a-z0-9_]{1,40}$，由小写字母开头，仅含小写字母/数字/下划线）");
            }
            if (sorted.containsKey(name)) {
                throw new IllegalStateException("Agent 工具名称重复：" + name);
            }
            if (tool.description() == null || tool.description().isBlank()) {
                throw new IllegalStateException("Agent 工具缺少 description：" + name);
            }
            if (tool.parameters() == null) {
                throw new IllegalStateException("Agent 工具 parameters 不能为 null：" + name);
            }
            sorted.put(name, tool);
        }
        this.toolsByName = Collections.unmodifiableMap(new LinkedHashMap<>(sorted));
    }

    /** 工具目录（按 name 排序，供系统提示词与 GET /api/agent/tools 使用）。 */
    public List<ToolDefinition> catalog() {
        List<ToolDefinition> catalog = new ArrayList<>(toolsByName.size());
        for (AgentTool tool : toolsByName.values()) {
            catalog.add(new ToolDefinition(tool.name(), tool.description(), tool.parameters()));
        }
        return List.copyOf(catalog);
    }

    /** 按名称查找工具。 */
    public Optional<AgentTool> find(String name) {
        if (name == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(toolsByName.get(name.strip()));
    }

    /** 已注册工具名（按 name 排序）。 */
    public List<String> names() {
        return List.copyOf(toolsByName.keySet());
    }
}
