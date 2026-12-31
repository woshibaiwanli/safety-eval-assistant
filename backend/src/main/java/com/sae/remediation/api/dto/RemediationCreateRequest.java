package com.sae.remediation.api.dto;

/**
 * POST /api/remediations 请求体：{issueId, mode?}。
 * mode 可空（缺省 = issue.state==CONFIRMED ? LIVE : DRAFT_REFERENCE）；
 * 显式传 LIVE 但问题单未确认 → 400 SAE-REM-1001（未确认仅本人可生成参考版）。
 */
public record RemediationCreateRequest(String issueId, String mode) {
}
