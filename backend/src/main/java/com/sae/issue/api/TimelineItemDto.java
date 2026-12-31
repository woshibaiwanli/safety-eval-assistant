package com.sae.issue.api;

import java.time.OffsetDateTime;

/** 问题单时间轴条目（audit_event 聚合；before/after 取审计 detail，可空）。 */
public record TimelineItemDto(OffsetDateTime at, String type, String actor, String summary,
                              String before, String after) {
}
