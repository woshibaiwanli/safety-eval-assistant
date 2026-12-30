package com.sae.kb.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 发布前校验清单（纯函数，不依赖仓储；发布前预览与发布时复检共用）。
 *
 * <p>blockers（任一存在则 passed=false，顺序固定）：NO_CLAUSES → BLANK_CLAUSE_NO → DUPLICATE_CLAUSE_NO →
 * EMPTY_CONTENT → MISSING_DOMAIN_TAGS → MISSING_REVIEWER → MISSING_EFFECTIVE_DATE。<br>
 * warnings（不阻塞）：CUSTOM_UNVERIFIED、NO_ANCHORS（汇总一条）、UNSPECIFIED_MANDATORY（汇总一条）。</p>
 */
public final class PublishChecklist {

    private PublishChecklist() {
    }

    public static CheckResult evaluate(DocumentMeta meta, VersionMeta version, List<ClauseView> clauses) {
        List<ClauseView> list = clauses == null ? List.of() : clauses;
        List<CheckItem> blockers = new ArrayList<>();
        List<CheckItem> warnings = new ArrayList<>();

        if (list.isEmpty()) {
            blockers.add(new CheckItem("NO_CLAUSES", null, "版本下没有条款，请先解析或新增条款"));
        } else {
            // ① 条款号为空
            for (int i = 0; i < list.size(); i++) {
                ClauseView clause = list.get(i);
                if (clause.clauseNo() == null || clause.clauseNo().isBlank()) {
                    blockers.add(new CheckItem("BLANK_CLAUSE_NO", clause.clauseId(),
                            "第 " + (i + 1) + " 条条款号为空，请填写条款号"));
                }
            }
            // ② 条款号重复（trim 后比较；重复的每一行都报）
            Map<String, Integer> counts = new HashMap<>();
            for (ClauseView clause : list) {
                String key = clause.clauseNo() == null ? "" : clause.clauseNo().trim();
                if (!key.isEmpty()) {
                    counts.merge(key, 1, Integer::sum);
                }
            }
            for (ClauseView clause : list) {
                String key = clause.clauseNo() == null ? "" : clause.clauseNo().trim();
                if (!key.isEmpty() && counts.getOrDefault(key, 0) > 1) {
                    blockers.add(new CheckItem("DUPLICATE_CLAUSE_NO", clause.clauseId(), "条款号重复：" + key));
                }
            }
            // ③ 正文为空
            for (ClauseView clause : list) {
                if (clause.textContent() == null || clause.textContent().isBlank()) {
                    blockers.add(new CheckItem("EMPTY_CONTENT", clause.clauseId(),
                            "第 " + label(clause) + " 条正文为空，请补充条款正文"));
                }
            }
            // ④ 缺少领域标签
            for (ClauseView clause : list) {
                List<String> tags = clause.domainTags();
                boolean hasTag = false;
                if (tags != null) {
                    for (String tag : tags) {
                        if (tag != null && !tag.isBlank()) {
                            hasTag = true;
                            break;
                        }
                    }
                }
                if (!hasTag) {
                    blockers.add(new CheckItem("MISSING_DOMAIN_TAGS", clause.clauseId(),
                            "第 " + label(clause) + " 条缺少领域标签"));
                }
            }
        }

        // ⑤ 核对人/核对日期
        boolean reviewerMissing = version == null || version.reviewerName() == null
                || version.reviewerName().isBlank() || version.reviewerDate() == null;
        if (reviewerMissing) {
            blockers.add(new CheckItem("MISSING_REVIEWER", null, "未填写核对人/核对日期，请在版本信息中补充"));
        }
        // ⑥ 实施日期
        if (version == null || version.effectiveDate() == null) {
            blockers.add(new CheckItem("MISSING_EFFECTIVE_DATE", null, "未填写实施日期"));
        }

        // warnings
        if (meta != null && meta.sourceType() == SourceType.CUSTOM) {
            warnings.add(new CheckItem("CUSTOM_UNVERIFIED", null, "自定义标准，未经官方核验，发布后仅作演示/内部参考"));
        }
        int withoutAnchors = 0;
        int unspecified = 0;
        for (ClauseView clause : list) {
            if (clause.anchors() == null || clause.anchors().isEmpty()) {
                withoutAnchors++;
            }
            if (clause.mandatory() == null || clause.mandatory() == Mandatory.UNSPECIFIED) {
                unspecified++;
            }
        }
        if (withoutAnchors > 0) {
            warnings.add(new CheckItem("NO_ANCHORS", null, withoutAnchors + " 条条款没有原文锚点"));
        }
        if (unspecified > 0) {
            warnings.add(new CheckItem("UNSPECIFIED_MANDATORY", null, unspecified + " 条条款未标注强制/推荐属性"));
        }
        return new CheckResult(blockers.isEmpty(), blockers, warnings);
    }

    /** 报告文案里“第 X 条”的 X：优先用条款号，空则用占位。 */
    private static String label(ClauseView clause) {
        if (clause.clauseNo() != null && !clause.clauseNo().isBlank()) {
            return clause.clauseNo().trim();
        }
        return "（未编号）";
    }
}
