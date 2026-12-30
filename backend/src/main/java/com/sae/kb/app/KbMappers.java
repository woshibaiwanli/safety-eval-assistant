package com.sae.kb.app;

import com.sae.kb.api.dto.AnchorInput;
import com.sae.kb.api.dto.AnchorDto;
import com.sae.kb.domain.Anchor;
import com.sae.kb.domain.CheckItem;
import com.sae.kb.api.dto.CheckItemDto;
import com.sae.kb.api.dto.ClauseDto;
import com.sae.kb.api.dto.CurrentVersionDto;
import com.sae.kb.api.dto.DocumentDto;
import com.sae.kb.api.dto.VersionDto;
import com.sae.kb.infra.KbClauseRepository.ClauseRow;
import com.sae.kb.infra.StandardDocumentRepository.CurrentVersionRow;
import com.sae.kb.infra.StandardDocumentRepository.DocumentRow;
import com.sae.kb.infra.StandardDocumentRepository.DocumentSummary;
import com.sae.kb.infra.StandardVersionRepository.VersionRow;
import com.sae.common.domain.FieldErrorItem;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** kb 模块的 DTO 映射与入参校验小工具（app 层内部共用，无状态）。 */
final class KbMappers {

    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private KbMappers() {
    }

    // ------------------------------------------------------------------ 时间与 DTO 映射

    static OffsetDateTime displayTime(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(DISPLAY_OFFSET);
    }

    static String str(Long value) {
        return value == null ? null : String.valueOf(value);
    }

    static CurrentVersionDto toCurrentVersionDto(CurrentVersionRow cv) {
        if (cv == null) {
            return null;
        }
        return new CurrentVersionDto(
                String.valueOf(cv.versionId()),
                cv.versionLabel(),
                cv.effectStatus().name(),
                cv.isCurrent(),
                displayTime(cv.publishedAt()),
                cv.publishedClauseCount(),
                cv.effectiveDate());
    }

    static DocumentDto toDocumentDto(DocumentRow d, CurrentVersionRow cv, int versionCount) {
        return new DocumentDto(
                String.valueOf(d.id()),
                d.name(),
                d.standardNo(),
                d.issuingBody(),
                d.publishDate(),
                d.effectiveDate(),
                d.standardLevel(),
                d.industryCode(),
                d.scope(),
                d.sourceUrl(),
                d.sourceType().name(),
                d.isCustomUnverified(),
                d.lifecycleState().name(),
                d.effectStatus().name(),
                str(d.supersededByDocumentId()),
                toCurrentVersionDto(cv),
                versionCount,
                d.version(),
                displayTime(d.createdAt()),
                displayTime(d.updatedAt()));
    }

    static DocumentDto toDocumentSummaryDto(DocumentSummary summary) {
        return toDocumentDto(summary.document(), summary.currentVersion(), summary.versionCount());
    }

    static VersionDto toVersionDto(VersionRow v, int clauseCount) {
        return new VersionDto(
                String.valueOf(v.id()),
                String.valueOf(v.documentId()),
                v.versionLabel(),
                v.versionNo(),
                v.effectStatus().name(),
                v.isCurrent(),
                v.isCustomUnverified(),
                v.effectiveDate(),
                v.reviewerName(),
                v.reviewerDate(),
                v.publishedNote(),
                str(v.basedOnVersionId()),
                str(v.sourceFileId()),
                v.sourceFileName(),
                v.sourceSha256(),
                v.sourcePageCount(),
                v.parseState().name(),
                v.parseErrorCode(),
                v.parseErrorMessage(),
                displayTime(v.publishedAt()),
                str(v.publishedBy()),
                v.publishedClauseCount(),
                clauseCount,
                v.chunkCount(),
                v.indexVersion(),
                str(v.supersededByVersionId()),
                v.version(),
                displayTime(v.createdAt()),
                displayTime(v.updatedAt()));
    }

    static ClauseDto toClauseDto(ClauseRow c) {
        List<AnchorDto> anchors = new ArrayList<>();
        if (c.anchors() != null) {
            for (Anchor a : c.anchors()) {
                anchors.add(new AnchorDto(a.page(), a.charStart(), a.charEnd(), a.clauseNoPath(), a.fileId()));
            }
        }
        return new ClauseDto(
                String.valueOf(c.id()),
                String.valueOf(c.standardVersionId()),
                String.valueOf(c.documentId()),
                c.clauseNo(),
                c.clausePath(),
                c.title(),
                c.textContent(),
                c.textHash(),
                c.clauseLevel(),
                c.mandatory().name(),
                c.industryCode(),
                c.domainTags(),
                anchors,
                c.status().name(),
                c.sortNo(),
                c.version(),
                displayTime(c.updatedAt()));
    }

    static List<CheckItemDto> toCheckItemDtos(List<CheckItem> items) {
        List<CheckItemDto> result = new ArrayList<>();
        if (items != null) {
            for (CheckItem item : items) {
                result.add(new CheckItemDto(item.code(), str(item.clauseId()), item.message()));
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ 入参校验

    /**
     * 校验并清理文本：required 时为空报错；超长报错；返回 trim 后的值（raw 为 null 且非必填时返回 null）。
     */
    static String checkText(List<FieldErrorItem> errors, String field, String raw, int maxLen, boolean required,
                            String label) {
        if (raw == null) {
            if (required) {
                errors.add(FieldErrorItem.of(field, label + "不能为空"));
            }
            return null;
        }
        String value = raw.trim();
        if (required && value.isEmpty()) {
            errors.add(new FieldErrorItem(field, raw, label + "不能为空"));
            return value;
        }
        if (value.length() > maxLen) {
            errors.add(new FieldErrorItem(field, raw, label + "不能超过 " + maxLen + " 字"));
        }
        return value;
    }

    /** 解析 yyyy-MM-dd 日期：null → null（不改）；空串或格式错误 → 字段错误并返回 null。 */
    static LocalDate parseDate(List<FieldErrorItem> errors, String field, String raw, String label) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            errors.add(new FieldErrorItem(field, raw, label + "格式应为 yyyy-MM-dd"));
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            errors.add(new FieldErrorItem(field, raw, label + "格式应为 yyyy-MM-dd"));
            return null;
        }
    }

    /** 解析数字字符串 id：null/空白 → null；非数字 → 字段错误。 */
    static Long parseLong(List<FieldErrorItem> errors, String field, String raw, String label) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            errors.add(new FieldErrorItem(field, raw, label + "必须是数字字符串"));
            return null;
        }
    }

    /**
     * 清理领域标签：trim、去空、按首次出现顺序去重；required 时清理后不能为空；最多 20 个、每项 ≤32 字。
     */
    static List<String> cleanTags(List<FieldErrorItem> errors, String field, List<String> raw, boolean required,
                                  String label) {
        LinkedHashSet<String> cleaned = new LinkedHashSet<>();
        if (raw != null) {
            for (String tag : raw) {
                if (tag != null && !tag.isBlank()) {
                    cleaned.add(tag.trim());
                }
            }
        }
        if (required && cleaned.isEmpty()) {
            errors.add(FieldErrorItem.of(field, label + "至少填写一个"));
            return List.of();
        }
        if (cleaned.size() > 20) {
            errors.add(FieldErrorItem.of(field, label + "最多 20 个"));
        }
        for (String tag : cleaned) {
            if (tag.length() > 32) {
                errors.add(new FieldErrorItem(field, tag, label + "每项不能超过 32 字"));
                break;
            }
        }
        return List.copyOf(cleaned);
    }

    /** 校验并转换锚点入参：page≥1、charStart≥0、charEnd&gt;charStart；clauseNoPath 缺省取条款号。 */
    static List<Anchor> toAnchors(List<FieldErrorItem> errors, List<AnchorInput> inputs, String defaultClauseNo) {
        List<Anchor> result = new ArrayList<>();
        if (inputs == null) {
            return result;
        }
        for (int i = 0; i < inputs.size(); i++) {
            AnchorInput in = inputs.get(i);
            if (in == null) {
                errors.add(new FieldErrorItem("anchors", null, "第 " + (i + 1) + " 个锚点不能为空"));
                continue;
            }
            Integer page = in.page();
            Integer charStart = in.charStart();
            Integer charEnd = in.charEnd();
            if (page == null || page < 1) {
                errors.add(new FieldErrorItem("anchors", in, "第 " + (i + 1) + " 个锚点 page 必须 ≥ 1"));
                continue;
            }
            if (charStart == null || charStart < 0) {
                errors.add(new FieldErrorItem("anchors", in, "第 " + (i + 1) + " 个锚点 charStart 必须 ≥ 0"));
                continue;
            }
            if (charEnd == null || charEnd <= charStart) {
                errors.add(new FieldErrorItem("anchors", in, "第 " + (i + 1) + " 个锚点 charEnd 必须大于 charStart"));
                continue;
            }
            String path = in.clauseNoPath() == null || in.clauseNoPath().isBlank()
                    ? (defaultClauseNo == null ? "" : defaultClauseNo) : in.clauseNoPath().trim();
            String fileId = in.fileId() == null || in.fileId().isBlank() ? null : in.fileId().trim();
            result.add(new Anchor(page, charStart, charEnd, path, fileId));
        }
        return result;
    }

    static String truncate(String value, int maxLen) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }
}
