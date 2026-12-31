package com.sae.interpret.api.dto;

import com.sae.ai.api.AiEnvelope;
import java.util.List;

/**
 * F2 条款解读响应（POST /api/ai/clause-interpret，m4-spec §5，字段名不得改）。
 * 响应不含名为 score/points/deduction 的数值字段；linkedRules[].level 为规则等级字符串（与 F1 一致，允许）。
 */
public record InterpretResponse(
        ClauseDto clause,
        ProfileDto profile,
        boolean genericVersion,
        InterpretationDto interpretation,
        List<InterpretLinkedRuleDto> linkedRules,
        AiEnvelope ai,
        int tookMs) {
}
