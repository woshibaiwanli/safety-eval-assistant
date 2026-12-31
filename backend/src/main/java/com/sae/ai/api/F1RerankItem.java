package com.sae.ai.api;

/** 单条重排结论：clauseId 必须属于传入候选；relevance=STRONG/WEAK/NONE；confidence=HIGH/MEDIUM/LOW；reason ≤120 字。 */
public record F1RerankItem(String clauseId, String relevance, String confidence, String reason) {
}
