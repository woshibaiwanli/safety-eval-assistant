package com.sae.agent.domain;

import java.util.List;

/**
 * 工具参数定义（供模型提示词、工具目录接口与入参校验共用）。
 *
 * @param name        参数名
 * @param type        参数类型：STRING / INTEGER / NUMBER / BOOLEAN
 * @param required    是否必填
 * @param description 参数说明（中文）
 * @param enumValues  可选枚举值（无枚举时为 null 或空列表）
 */
public record ToolParameter(String name, String type, boolean required, String description,
                            List<String> enumValues) {

    /** 允许的参数类型（与工具协议一致）。 */
    public static final String STRING = "STRING";
    public static final String INTEGER = "INTEGER";
    public static final String NUMBER = "NUMBER";
    public static final String BOOLEAN = "BOOLEAN";

    public ToolParameter {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("工具参数名不能为空");
        }
        if (!STRING.equals(type) && !INTEGER.equals(type) && !NUMBER.equals(type) && !BOOLEAN.equals(type)) {
            throw new IllegalArgumentException("工具参数类型不合法：" + type + "（仅支持 STRING/INTEGER/NUMBER/BOOLEAN）");
        }
        if (description == null) {
            description = "";
        }
        enumValues = enumValues == null ? null : List.copyOf(enumValues);
    }

    public static ToolParameter str(String name, boolean required, String description) {
        return new ToolParameter(name, STRING, required, description, null);
    }

    public static ToolParameter integer(String name, boolean required, String description) {
        return new ToolParameter(name, INTEGER, required, description, null);
    }
}
