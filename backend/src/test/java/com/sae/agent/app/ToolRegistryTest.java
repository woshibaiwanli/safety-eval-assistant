package com.sae.agent.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.ToolParameter;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 工具注册表单测：名称规则/唯一性/description 非空校验、按 name 排序、查找与目录结构。 */
class ToolRegistryTest {

    private static AgentTool tool(String name, String description, List<ToolParameter> params) {
        return new AgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return description;
            }

            @Override
            public List<ToolParameter> parameters() {
                return params;
            }

            @Override
            public Object execute(Map<String, Object> arguments) {
                return Map.of();
            }
        };
    }

    @Test
    void catalogIsSortedByNameAndExposesParameters() {
        ToolRegistry registry = new ToolRegistry(List.of(
                tool("rule_lookup", "查规则", List.of(ToolParameter.str("clauseId", true, "条款 ID"))),
                tool("kb_search", "检索条款", List.of(ToolParameter.str("query", true, "检索词"))),
                tool("ledger_stats", "台账统计", List.of())));

        assertThat(registry.names()).containsExactly("kb_search", "ledger_stats", "rule_lookup");
        assertThat(registry.catalog()).extracting(d -> d.name())
                .containsExactly("kb_search", "ledger_stats", "rule_lookup");
        assertThat(registry.catalog().get(0).parameters()).hasSize(1);
        assertThat(registry.catalog().get(0).parameters().get(0).name()).isEqualTo("query");
        assertThat(registry.catalog().get(0).parameters().get(0).required()).isTrue();
        assertThat(registry.catalog().get(0).parameters().get(0).type()).isEqualTo("STRING");
        assertThat(registry.catalog().get(1).parameters()).isEmpty();

        assertThat(registry.find("kb_search")).isPresent();
        assertThat(registry.find(" kb_search ")).isPresent();
        assertThat(registry.find("unknown")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
    }

    @Test
    void invalidNamesAreRejected() {
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("Kb_Search", "x", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("名称不合法");
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("a", "x", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("名称不合法");
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("kb-search", "x", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("名称不合法");
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("1kb", "x", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("名称不合法");
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool(null, "x", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("名称不合法");
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("a" + "b".repeat(41), "x", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("名称不合法");
    }

    @Test
    void duplicateNameIsRejected() {
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("kb_search", "a", List.of()),
                tool("kb_search", "b", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("名称重复");
    }

    @Test
    void blankDescriptionIsRejected() {
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("kb_search", "   ", List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("description");
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("kb_search", null, List.of()))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("description");
    }

    @Test
    void nullParametersIsRejected() {
        assertThatThrownBy(() -> new ToolRegistry(List.of(tool("kb_search", "desc", null))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("parameters");
    }
}
