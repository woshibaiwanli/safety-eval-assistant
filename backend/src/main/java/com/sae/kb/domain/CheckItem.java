package com.sae.kb.domain;

/**
 * 发布校验的一条结果（blocker 或 warning）。
 *
 * @param code     校验项编码（NO_CLAUSES / BLANK_CLAUSE_NO / DUPLICATE_CLAUSE_NO / EMPTY_CONTENT / MISSING_DOMAIN_TAGS /
 *                 MISSING_REVIEWER / MISSING_EFFECTIVE_DATE / CUSTOM_UNVERIFIED / NO_ANCHORS / UNSPECIFIED_MANDATORY）
 * @param clauseId 关联条款 id（无关联时为 null）
 * @param message  面向用户的中文说明
 */
public record CheckItem(String code, Long clauseId, String message) {
}
