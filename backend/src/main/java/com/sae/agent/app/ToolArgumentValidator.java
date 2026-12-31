package com.sae.agent.app;

import com.sae.agent.domain.AgentToolException;
import com.sae.agent.domain.ToolParameter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具入参校验与规范化（纯逻辑，无 Spring 依赖）。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>未知参数忽略（不进入结果，也不报错）；</li>
 *   <li>必填缺失或空白 → 错（如「参数 query 不能为空」）；可选缺失 → Omit；</li>
 *   <li>类型强制：STRING→字符串（去首尾空白）；INTEGER→整数（整值 Number 或纯数字串）；
 *       NUMBER→Number；BOOLEAN→Boolean 或 "true"/"false" 字符串；</li>
 *   <li>enumValues 非空时校验取值必须在枚举内；</li>
 *   <li>所有错误抛 {@link AgentToolException}（中文原因），由 ToolInvoker 转成 error 观察。</li>
 * </ul>
 */
public final class ToolArgumentValidator {

    private ToolArgumentValidator() {
    }

    /**
     * 按参数定义校验并规范化入参。
     *
     * @param parameters 工具参数定义（可为 null/空 = 无参数，入参全部忽略）
     * @param arguments  模型给出的原始参数（可为 null，视为空对象）
     * @return 规范化后的新 Map（只含已定义的参数，按定义顺序）
     * @throws AgentToolException 校验失败（中文原因）
     */
    public static Map<String, Object> validate(List<ToolParameter> parameters, Map<String, Object> arguments) {
        Map<String, Object> source = arguments == null ? Map.of() : arguments;
        Map<String, Object> result = new LinkedHashMap<>();
        if (parameters == null || parameters.isEmpty()) {
            return result;
        }
        for (ToolParameter parameter : parameters) {
            Object raw = source.get(parameter.name());
            if (raw == null) {
                if (parameter.required()) {
                    throw new AgentToolException("参数 " + parameter.name() + " 不能为空");
                }
                continue;
            }
            if (raw instanceof String text && text.isBlank()) {
                if (parameter.required()) {
                    throw new AgentToolException("参数 " + parameter.name() + " 不能为空");
                }
                continue;
            }
            Object normalized = coerce(parameter, raw);
            validateEnum(parameter, normalized);
            result.put(parameter.name(), normalized);
        }
        return result;
    }

    private static Object coerce(ToolParameter parameter, Object raw) {
        String name = parameter.name();
        return switch (parameter.type()) {
            case ToolParameter.STRING -> coerceString(name, raw);
            case ToolParameter.INTEGER -> coerceInteger(name, raw);
            case ToolParameter.NUMBER -> coerceNumber(name, raw);
            case ToolParameter.BOOLEAN -> coerceBoolean(name, raw);
            default -> throw new AgentToolException("参数 " + name + " 的类型定义不支持：" + parameter.type());
        };
    }

    private static String coerceString(String name, Object raw) {
        if (raw instanceof String text) {
            return text.strip();
        }
        throw new AgentToolException("参数 " + name + " 必须是字符串");
    }

    private static Object coerceInteger(String name, Object raw) {
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            long value = ((Number) raw).longValue();
            return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? (Object) (int) value : (Object) value;
        }
        if (raw instanceof BigInteger big) {
            return toIntegerResult(name, big);
        }
        if (raw instanceof BigDecimal decimal) {
            try {
                return toIntegerResult(name, decimal.toBigIntegerExact());
            } catch (ArithmeticException ex) {
                throw new AgentToolException("参数 " + name + " 必须是整数");
            }
        }
        if (raw instanceof Double || raw instanceof Float) {
            double value = ((Number) raw).doubleValue();
            if (Double.isNaN(value) || Double.isInfinite(value) || value != Math.rint(value)
                    || Math.abs(value) > 9.0e15) {
                throw new AgentToolException("参数 " + name + " 必须是整数");
            }
            long longValue = (long) value;
            return longValue >= Integer.MIN_VALUE && longValue <= Integer.MAX_VALUE
                    ? (Object) (int) longValue : (Object) longValue;
        }
        if (raw instanceof Number other) {
            try {
                return toIntegerResult(name, new BigDecimal(other.toString()).toBigIntegerExact());
            } catch (NumberFormatException | ArithmeticException ex) {
                throw new AgentToolException("参数 " + name + " 必须是整数");
            }
        }
        if (raw instanceof String text) {
            String trimmed = text.strip();
            if (trimmed.matches("[+-]?\\d{1,18}")) {
                try {
                    return toIntegerResult(name, new BigInteger(trimmed));
                } catch (NumberFormatException ex) {
                    throw new AgentToolException("参数 " + name + " 必须是整数");
                }
            }
            throw new AgentToolException("参数 " + name + " 必须是整数");
        }
        throw new AgentToolException("参数 " + name + " 必须是整数");
    }

    private static Object toIntegerResult(String name, BigInteger value) {
        if (value.bitLength() > 62) {
            throw new AgentToolException("参数 " + name + " 必须是整数");
        }
        long longValue = value.longValue();
        return longValue >= Integer.MIN_VALUE && longValue <= Integer.MAX_VALUE
                ? (Object) (int) longValue : (Object) longValue;
    }

    private static Number coerceNumber(String name, Object raw) {
        if (raw instanceof Number number) {
            return number;
        }
        throw new AgentToolException("参数 " + name + " 必须是数字");
    }

    private static Boolean coerceBoolean(String name, Object raw) {
        if (raw instanceof Boolean bool) {
            return bool;
        }
        if (raw instanceof String text) {
            String trimmed = text.strip();
            if ("true".equalsIgnoreCase(trimmed)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(trimmed)) {
                return Boolean.FALSE;
            }
        }
        throw new AgentToolException("参数 " + name + " 必须是布尔值（true/false）");
    }

    private static void validateEnum(ToolParameter parameter, Object value) {
        List<String> enumValues = parameter.enumValues();
        if (enumValues == null || enumValues.isEmpty()) {
            return;
        }
        String candidate = String.valueOf(value);
        if (!enumValues.contains(candidate)) {
            throw new AgentToolException("参数 " + parameter.name() + " 必须是以下值之一：" + String.join("、", enumValues));
        }
    }
}
