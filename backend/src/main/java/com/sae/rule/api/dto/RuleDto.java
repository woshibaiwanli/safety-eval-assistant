package com.sae.rule.api.dto;

import com.sae.rule.domain.CalcMode;
import com.sae.rule.domain.Rule;
import com.sae.rule.domain.StepTier;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 规则出参（字段名与形态见 M2 契约 §4.4）。
 *
 * <p>ruleId/standardVersionId/clauseId/reviewedBy/publishedBy 为字符串（可空）；分值为 BigDecimal → JSON number；
 * stepTiers 仅 calcMode=STEP 时非空；时间带 +08:00 偏移。</p>
 */
public record RuleDto(
        String ruleId,
        String ruleCode,
        int ruleVersion,
        String title,
        String ruleText,
        String level,
        String issueType,
        String standardVersionId,
        String clauseId,
        String scoringUnit,
        String calcMode,
        BigDecimal unitPoints,
        BigDecimal rangeMin,
        BigDecimal rangeMax,
        List<StepTier> stepTiers,
        BigDecimal maxPoints,
        boolean stackable,
        String state,
        boolean isCurrent,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String sourceNote,
        String reviewedBy,
        OffsetDateTime reviewedAt,
        String publishedBy,
        OffsetDateTime publishedAt,
        int version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    public static RuleDto from(Rule r) {
        return new RuleDto(
                String.valueOf(r.id()),
                r.ruleCode(),
                r.ruleVersion(),
                r.title(),
                r.ruleText(),
                r.level().name(),
                r.issueType(),
                idText(r.standardVersionId()),
                idText(r.clauseId()),
                r.scoringUnit().name(),
                r.calcMode().name(),
                r.unitPoints(),
                r.rangeMin(),
                r.rangeMax(),
                r.calcMode() == CalcMode.STEP ? r.stepTiers() : null,
                r.maxPoints(),
                r.stackable(),
                r.state().name(),
                r.isCurrent(),
                r.effectiveFrom(),
                r.effectiveTo(),
                r.sourceNote(),
                idText(r.reviewedBy()),
                displayTime(r.reviewedAt()),
                idText(r.publishedBy()),
                displayTime(r.publishedAt()),
                r.version(),
                displayTime(r.createdAt()),
                displayTime(r.updatedAt()));
    }

    private static String idText(Long id) {
        return id == null ? null : String.valueOf(id);
    }

    private static OffsetDateTime displayTime(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
