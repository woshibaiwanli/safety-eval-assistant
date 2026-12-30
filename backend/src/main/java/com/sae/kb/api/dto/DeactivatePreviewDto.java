package com.sae.kb.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 停用/替代预览出参。
 *
 * <p>affectedIssues / affectedInLedger / sample 在 M2 恒为 0 / 0 / []（M2 尚无问题单与台账表，M5 接入真实统计）。</p>
 */
public record DeactivatePreviewDto(
        String action,
        String versionId,
        String effectStatusAfter,
        int affectedIssues,
        int affectedInLedger,
        List<Object> sample,
        List<String> warnings,
        String confirmToken,
        OffsetDateTime expiresAt) {
}
