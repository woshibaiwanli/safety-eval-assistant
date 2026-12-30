package com.sae.kb.api.dto;

/** 条款拆分结果：原条款（前半）与新条款（后半）。 */
public record SplitResultDto(ClauseDto clause, ClauseDto newClause) {
}
