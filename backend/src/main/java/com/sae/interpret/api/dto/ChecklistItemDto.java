package com.sae.interpret.api.dto;

/** 核查清单项：type ∈ DOCUMENT | SITE | PERSON。 */
public record ChecklistItemDto(String type, String object, String action, String evidence, String judgment,
                               String sampling) {
}
