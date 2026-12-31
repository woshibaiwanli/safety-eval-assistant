package com.sae.agent.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sae.agent.domain.AgentToolException;
import com.sae.agent.domain.ToolParameter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 工具入参校验与规范化单测。 */
class ToolArgumentValidatorTest {

    private static final List<ToolParameter> PARAMS = List.of(
            ToolParameter.str("query", true, "检索词"),
            ToolParameter.integer("topK", false, "返回条数"),
            new ToolParameter("weight", ToolParameter.NUMBER, false, "权重", null),
            new ToolParameter("strict", ToolParameter.BOOLEAN, false, "严格模式", null),
            new ToolParameter("level", ToolParameter.STRING, false, "等级", List.of("HIGH", "MEDIUM", "LOW")));

    private static Map<String, Object> args(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @Test
    void requiredStringIsTrimmedAndUnknownArgumentsAreIgnored() {
        Map<String, Object> result = ToolArgumentValidator.validate(PARAMS,
                args("query", "  灭火器检查  ", "unknown", "忽略我", "another", 123));

        assertThat(result).containsExactlyEntriesOf(Map.of("query", "灭火器检查"));
    }

    @Test
    void missingOrBlankRequiredArgumentFailsWithChineseMessage() {
        assertInvalid(args("topK", 3), "参数 query 不能为空");
        assertInvalid(args("query", "   "), "参数 query 不能为空");
        assertInvalid(args("query", null), "参数 query 不能为空");
        assertInvalid(null, "参数 query 不能为空");
    }

    @Test
    void optionalMissingOrBlankIsOmitted() {
        Map<String, Object> result = ToolArgumentValidator.validate(PARAMS,
                args("query", "x", "topK", null, "weight", "  ", "strict", ""));

        assertThat(result).containsOnlyKeys("query");
    }

    @Test
    void integerCoercionAcceptsIntegralNumbersAndDigitStrings() {
        assertThat(validate(args("query", "x", "topK", 3))).containsEntry("topK", 3);
        assertThat(validate(args("query", "x", "topK", 3L))).containsEntry("topK", 3);
        assertThat(validate(args("query", "x", "topK", 3.0d))).containsEntry("topK", 3);
        assertThat(validate(args("query", "x", "topK", " 5 "))).containsEntry("topK", 5);
        assertThat(validate(args("query", "x", "topK", "-2"))).containsEntry("topK", -2);
        assertThat(validate(args("query", "x", "topK", 3000000000L))).containsEntry("topK", 3000000000L);
    }

    @Test
    void integerCoercionRejectsFractionalOrNonNumericValues() {
        assertInvalid(args("query", "x", "topK", 3.5d), "参数 topK 必须是整数");
        assertInvalid(args("query", "x", "topK", "3.5"), "参数 topK 必须是整数");
        assertInvalid(args("query", "x", "topK", "abc"), "参数 topK 必须是整数");
        assertInvalid(args("query", "x", "topK", true), "参数 topK 必须是整数");
        assertInvalid(args("query", "x", "topK", new Object()), "参数 topK 必须是整数");
    }

    @Test
    void numberCoercionAcceptsNumberOnly() {
        assertThat(validate(args("query", "x", "weight", 0.5d))).containsEntry("weight", 0.5d);
        assertThat(validate(args("query", "x", "weight", 2))).containsEntry("weight", 2);
        assertInvalid(args("query", "x", "weight", "0.5"), "参数 weight 必须是数字");
        assertInvalid(args("query", "x", "weight", true), "参数 weight 必须是数字");
    }

    @Test
    void booleanCoercionAcceptsBooleanAndTrueFalseStrings() {
        assertThat(validate(args("query", "x", "strict", true))).containsEntry("strict", true);
        assertThat(validate(args("query", "x", "strict", "FALSE"))).containsEntry("strict", false);
        assertThat(validate(args("query", "x", "strict", " true "))).containsEntry("strict", true);
        assertInvalid(args("query", "x", "strict", "yes"), "参数 strict 必须是布尔值");
        assertInvalid(args("query", "x", "strict", 1), "参数 strict 必须是布尔值");
    }

    @Test
    void stringCoercionRejectsNonString() {
        assertInvalid(args("query", 123), "参数 query 必须是字符串");
        assertInvalid(args("query", true), "参数 query 必须是字符串");
    }

    @Test
    void enumValuesAreValidated() {
        assertThat(validate(args("query", "x", "level", "HIGH"))).containsEntry("level", "HIGH");
        assertInvalid(args("query", "x", "level", "high"), "参数 level 必须是以下值之一：HIGH、MEDIUM、LOW");
        assertInvalid(args("query", "x", "level", "URGENT"), "参数 level 必须是以下值之一：HIGH、MEDIUM、LOW");
    }

    @Test
    void noParametersIgnoresAllArguments() {
        assertThat(ToolArgumentValidator.validate(List.of(), args("a", 1))).isEmpty();
        assertThat(ToolArgumentValidator.validate(null, args("a", 1))).isEmpty();
    }

    private static Map<String, Object> validate(Map<String, Object> arguments) {
        return ToolArgumentValidator.validate(PARAMS, arguments);
    }

    private static void assertInvalid(Map<String, Object> arguments, String expectedMessage) {
        AgentToolException ex = catchThrowableOfType(() -> ToolArgumentValidator.validate(PARAMS, arguments),
                AgentToolException.class);
        assertThat(ex).as("应校验失败：%s", arguments).isNotNull();
        assertThat(ex.getMessage()).contains(expectedMessage);
    }
}
