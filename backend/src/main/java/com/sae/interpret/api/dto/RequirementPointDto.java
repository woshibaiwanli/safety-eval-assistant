package com.sae.interpret.api.dto;

/**
 * 要求点：ORIGINAL 带 quote（条款原文子串），INFERENCE 无 quote（不得添加原文没有的强制义务）。
 * anchor 本期恒为 null（预留）。
 */
public record RequirementPointDto(String text, String sourceLabel, String quote, Object anchor) {

    public static RequirementPointDto of(String text, String sourceLabel, String quote) {
        return new RequirementPointDto(text, sourceLabel, quote, null);
    }
}
