package com.sae.issue.domain;

/** 追问项（与 ai.api.F3FollowUp / IssueDto.followups 字段一一对应；纯 domain，落库为 followups JSONB 数组）。 */
public record Followup(String field, String label, String why, String inputType,
                       boolean required, String options) {
}
