package com.sae.ai.app;

import com.sae.ai.api.F4Measure;
import com.sae.ai.api.F4RemediateCommand;
import com.sae.ai.api.F4RemediateResult;
import com.sae.ai.domain.MarkdownPromptTemplates;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * STUB 模式的 F4-1 单条整改模板化确定性策略（无模型调用、无随机；m5-spec §A4）。
 *
 * <p>关键映射：</p>
 * <ul>
 *   <li>时限：severity（缺省由 ruleLevel 映射）SEVERE→“立即（24 小时内）”、IMPORTANT→“3 个工作日”、
 *       GENERAL/缺省→“7 个工作日”；</li>
 *   <li>动作词按 defect 关键词：超压→“泄压并复检”、失效/损坏→“更换”、缺失/不足→“补配”、
 *       过期→“复检更换”、未检→“补做检查”、缺省→“整改”；</li>
 *   <li>owner：profileSummary 命中部门词（regex {@code [\u4e00-\u9fa5A-Za-z0-9（）]{2,16}部门}）取之，
 *       否则一律“【待确认责任部门】”，绝不编造姓名/电话；</li>
 *   <li>SEVERE 附加 2 条措施（专项排查/考核问责建议，均 AI_SUGGESTION）；</li>
 *   <li>预防措施引用条款频次时只复述 clauseExcerpt 已确认内容（正则 {@code 每[日周月季年\d一二三四五六七八九十]+}），
 *       无频次信息写“按 &lt;clauseNo&gt; 要求建立周期检查机制”。</li>
 * </ul>
 *
 * <p>与 {@link StubRerankPolicy} 同理放在 {@code ai.app}：入参/出参是 {@code com.sae.ai.api} 契约类型，
 * 本类仍是纯 Java（无 Spring/IO/随机），可独立单测。</p>
 */
public final class StubF4RemediatePolicy {

    public static final String PROMPT_KEY = MarkdownPromptTemplates.F4_REMEDIATE_KEY;
    public static final String PROMPT_VERSION = MarkdownPromptTemplates.F4_REMEDIATE_VERSION;
    public static final String MODEL_ID = StubRerankPolicy.MODEL_ID;

    static final String PENDING_OWNER = "【待确认责任部门】";
    static final String SOURCE_FACT = "BASED_ON_FACT";
    static final String SOURCE_AI = "AI_SUGGESTION";

    /** 部门词：profileSummary 中形如“××部门/×× 部门”的第一段。 */
    private static final Pattern DEPARTMENT_PATTERN = Pattern.compile("[\\u4e00-\\u9fa5A-Za-z0-9（）()]{2,16}部门");
    /** 条款频次表述（只复述条款已确认内容）。 */
    private static final Pattern FREQUENCY_PATTERN =
            Pattern.compile("每[日天周月季年\\d一二三四五六七八九十]+[^，。；；\\n]{0,12}");

    /** 输入 {@link F4RemediateCommand}，输出 succeeded=true 的 {@link F4RemediateResult}（确定性）。 */
    public F4RemediateResult remediate(F4RemediateCommand command) {
        String defect = command == null || command.defect() == null ? "" : command.defect().strip();
        String location = nullToEmpty(command == null ? null : command.location());
        String objectName = nullToEmpty(command == null ? null : command.objectName());
        String clauseNo = nullToEmpty(command == null ? null : command.clauseNo());
        String clauseExcerpt = nullToEmpty(command == null ? null : command.clauseExcerpt());
        String ruleLevel = nullToEmpty(command == null ? null : command.ruleLevel());
        String profileSummary = nullToEmpty(command == null ? null : command.profileSummary());

        // ---- severity 与时限
        String severity = normalizeSeverity(command == null ? null : command.severity(), ruleLevel);
        String deadline = deadlineFor(severity);

        // ---- owner：档案含部门信息取之，否则【待确认责任部门】
        String owner = resolveOwner(profileSummary);

        // ---- 纠正措施 2 条（BASED_ON_FACT）
        String actionWord = actionWordFor(defect);
        String target = !location.isBlank() && !objectName.isBlank()
                ? location + " 的 " + objectName
                : (!objectName.isBlank() ? objectName : (!location.isBlank() ? location : "现场涉事设施"));
        String corrective1Action = (!target.isBlank() ? "对 " + target + " " : "") + "立即" + actionWord;
        F4Measure corrective1 = new F4Measure(corrective1Action, objectName.isBlank() ? target : objectName,
                "缺陷消除并复检合格", owner, deadline, "复查现场并留存整改后记录/照片", SOURCE_FACT);
        String recordObject = objectName.isBlank() ? "相关设施" : objectName;
        F4Measure corrective2 = new F4Measure(
                "补齐 " + recordObject + " 检查记录并注明本次缺陷与处理结果",
                recordObject, "检查记录完整、可追溯", owner, deadline, "负责人复核记录并签字确认", SOURCE_FACT);
        List<F4Measure> corrective = List.of(corrective1, corrective2);

        // ---- 预防措施 3 条（①② BASED_ON_FACT；③ 培训交底 AI_SUGGESTION）
        F4Measure preventive1 = periodicCheckMeasure(clauseNo, clauseExcerpt, owner);
        F4Measure preventive2 = new F4Measure(
                "建立整改台账，由负责人复核并每月抽查一次",
                "整改台账", "台账完整且抽查留痕", owner, "每月",
                "月度抽查记录归档", SOURCE_FACT);
        F4Measure preventive3 = new F4Measure(
                "对相关岗位人员开展" + (objectName.isBlank() ? "安全操作" : objectName + "使用与检查")
                        + "培训与交底",
                "相关岗位人员", "培训覆盖相关岗位并留存签到记录", owner, "1 个月内",
                "培训签到与考核记录", SOURCE_AI);
        List<F4Measure> preventive = List.of(preventive1, preventive2, preventive3);

        // ---- 附加措施：仅 SEVERE
        List<F4Measure> extra = new ArrayList<>();
        if ("SEVERE".equals(severity)) {
            extra.add(new F4Measure("对同类设施开展专项排查，确认是否存在相同缺陷",
                    recordObject, "同类设施排查全覆盖", owner, "1 周内",
                    "排查记录与整改闭环清单", SOURCE_AI));
            extra.add(new F4Measure("将本次缺陷纳入安全绩效考核与问责（建议，按企业制度执行）",
                    "安全管理绩效", "按企业考核制度执行", owner, "考核周期内",
                    "考核结果记录", SOURCE_AI));
        }

        // 置信度：有条款依据或档案部门信息 → MEDIUM，否则 LOW（确定性）
        String confidence = (!clauseNo.isBlank() || !PENDING_OWNER.equals(owner)) ? "MEDIUM" : "LOW";

        return new F4RemediateResult(true, null, PROMPT_KEY, PROMPT_VERSION, MODEL_ID,
                corrective, preventive, List.copyOf(extra), confidence, List.of(), null, 0, 0, 0L, false);
    }

    /** severity 归一：入参优先，缺省由 ruleLevel 映射（CRITICAL/SERIOUS→SEVERE/IMPORTANT）。 */
    static String normalizeSeverity(String severity, String ruleLevel) {
        String s = severity == null ? "" : severity.strip().toUpperCase();
        if (s.equals("SEVERE") || s.equals("IMPORTANT") || s.equals("GENERAL")) {
            return s;
        }
        String level = ruleLevel == null ? "" : ruleLevel.strip().toUpperCase();
        return switch (level) {
            case "SEVERE", "CRITICAL" -> "SEVERE";
            case "IMPORTANT", "SERIOUS" -> "IMPORTANT";
            default -> "GENERAL";
        };
    }

    /** 时限映射。 */
    static String deadlineFor(String severity) {
        return switch (severity) {
            case "SEVERE" -> "立即（24 小时内）";
            case "IMPORTANT" -> "3 个工作日";
            default -> "7 个工作日";
        };
    }

    /** 动作词按 defect 关键词映射（缺省“整改”）。 */
    static String actionWordFor(String defect) {
        if (defect.contains("超压")) {
            return "泄压并复检";
        }
        if (defect.contains("失效") || defect.contains("损坏")) {
            return "更换";
        }
        if (defect.contains("缺失") || defect.contains("不足")) {
            return "补配";
        }
        if (defect.contains("过期")) {
            return "复检更换";
        }
        if (defect.contains("未检")) {
            return "补做检查";
        }
        return "整改";
    }

    /** owner：profileSummary 命中部门词取之，否则【待确认责任部门】。 */
    static String resolveOwner(String profileSummary) {
        if (profileSummary == null || profileSummary.isBlank()) {
            return PENDING_OWNER;
        }
        Matcher matcher = DEPARTMENT_PATTERN.matcher(profileSummary);
        if (matcher.find()) {
            return matcher.group().strip();
        }
        return PENDING_OWNER;
    }

    /** 周期检查机制：只复述条款已确认的频次内容；无频次信息则写通用表述。 */
    private static F4Measure periodicCheckMeasure(String clauseNo, String clauseExcerpt, String owner) {
        String clauseRef = clauseNo.isBlank() ? "相关条款" : clauseNo;
        String action;
        if (!clauseExcerpt.isBlank()) {
            Matcher matcher = FREQUENCY_PATTERN.matcher(clauseExcerpt);
            if (matcher.find()) {
                action = "按 " + clauseRef + " 要求执行周期检查（" + matcher.group().strip() + "）";
            } else {
                action = "按 " + clauseRef + " 要求建立周期检查机制";
            }
        } else {
            action = "按 " + clauseRef + " 要求建立周期检查机制";
        }
        return new F4Measure(action, "周期检查机制", "检查频次与记录符合条款要求", owner, "长期执行",
                "检查记录定期归档复核", SOURCE_FACT);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value.strip();
    }
}
