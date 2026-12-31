package com.sae.retrieval.api.dto;

/** 反馈创建结果（201）：{feedbackId, state}；M3 新建反馈恒为 PENDING。 */
public record FeedbackCreatedDto(String feedbackId, String state) {
}
