package com.sae.ai.api;

/** 告警：code 取自 M0 冻结集合（INJECTION_SUSPECTED / FACT_UNSOURCED / DEGRADED / LOW_CONFIDENCE 等）。 */
public record AiWarning(String code, String message) {
}
