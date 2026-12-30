package com.sae.rule.api.dto;

import com.sae.rule.domain.RuleFieldDiff;
import com.sae.rule.domain.RuleImportRowParser;
import java.util.List;

/**
 * 规则导入预览/提交结果（字段名与形态见 M2 契约 §4.4）。
 *
 * <p>rows 含每个非空数据行的动作（CREATE / UPDATE_DRAFT / NEW_VERSION / UNCHANGED / ERROR）与 changes；
 * errors 为逐行错误列表（rowNo 为 Excel 1 基行号）；rules 仅 commit=true 成功时非空
 * （[{ruleId, ruleCode, ruleVersion, action}]，action 为实际落库动作）。</p>
 */
public record ImportResultDto(
        boolean commit,
        boolean canCommit,
        Summary summary,
        List<RowResult> rows,
        List<RuleImportRowParser.RowError> errors,
        List<ImportedRule> rules) {

    /** 汇总：totalRows 为非空数据行数；errors 为错误条目数（errors 列表长度）。 */
    public record Summary(int totalRows, int create, int updateDraft, int newVersion, int unchanged, int errors) {
    }

    /**
     * 单行结果：ruleId 仅 UPDATE_DRAFT 时为草稿 id，其余为 null；ruleVersion：CREATE→1、NEW_VERSION→最新版本+1、
     * UPDATE_DRAFT→草稿版本、UNCHANGED→对应版本号、ERROR→null；messages 在 ERROR 行为错误消息列表。
     */
    public record RowResult(
            int rowNo,
            String ruleCode,
            String action,
            String ruleId,
            Integer ruleVersion,
            List<RuleFieldDiff.Change> changes,
            List<String> messages) {
    }

    /** 提交成功后实际落库的一条（action：CREATE / UPDATE_DRAFT / NEW_VERSION）。 */
    public record ImportedRule(String ruleId, String ruleCode, int ruleVersion, String action) {
    }
}
