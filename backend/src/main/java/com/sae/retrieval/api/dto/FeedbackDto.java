package com.sae.retrieval.api.dto;

import java.time.OffsetDateTime;

/** 反馈出参（GET /api/retrieval/feedback）：createdBy 为用户 id 字符串；时间带 +08:00。 */
public record FeedbackDto(
        String feedbackId,
        String retrievalLogId,
        String clauseId,
        String reason,
        String note,
        String state,
        String createdBy,
        OffsetDateTime createdAt,
        OffsetDateTime handledAt) {
}
