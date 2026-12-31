package com.sae.remediation.api.dto;

/**
 * 措施条目（元素结构同 ai.api.F4Measure）：
 * 动作/对象/程度/责任/时限/验证/来源。
 *
 * <p>sourceLabel：BASED_ON_FACT（基于事实）| AI_SUGGESTION（AI 建议）；缺省按 BASED_ON_FACT 处理。</p>
 */
public record MeasureDto(
        String action,
        String object,
        String degree,
        String owner,
        String deadline,
        String verification,
        String sourceLabel) {

    public static MeasureDto of(String action, String object, String degree, String owner,
                                String deadline, String verification, String sourceLabel) {
        return new MeasureDto(action, object, degree, owner, deadline, verification, sourceLabel);
    }
}
