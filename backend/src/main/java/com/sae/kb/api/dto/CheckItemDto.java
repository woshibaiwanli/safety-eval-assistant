package com.sae.kb.api.dto;

/** 发布校验的一条 blocker / warning 出参（clauseId 为字符串，无关联时为 null）。 */
public record CheckItemDto(String code, String clauseId, String message) {
}
