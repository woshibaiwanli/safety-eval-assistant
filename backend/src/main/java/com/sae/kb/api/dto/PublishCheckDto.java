package com.sae.kb.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** 发布前校验结果出参；checkToken 一次性，发布时回传并由服务端消费。 */
public record PublishCheckDto(
        boolean passed,
        int clauseCount,
        List<CheckItemDto> blockers,
        List<CheckItemDto> warnings,
        String checkToken,
        OffsetDateTime expiresAt) {
}
