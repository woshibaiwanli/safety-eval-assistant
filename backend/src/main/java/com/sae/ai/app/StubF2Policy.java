package com.sae.ai.app;

import com.sae.ai.api.F2InterpretCommand;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * STUB 模式的 F2 条款解读确定性策略（纯 Java、无模型调用、无随机）：按条款原文句子拆解要求点，
 * 结合档案摘要生成核查清单/责任建议/待补充信息；任何输出不含 score/points/level/deduction 数值字段。
 *
 * <p>放在 {@code ai.app}（与 {@link StubRerankPolicy} 同理）：入参是 {@code com.sae.ai.api} 契约类型，
 * 而 ArchUnit 的 {@code domainIsFrameworkFree} 要求 domain 只依赖 JDK 与 {@code ..domain..}。
 * 本类仍是纯 Java（无 Spring/IO/随机），可独立单测；输出为合法 JSON 字符串（手动转义 {@code "} 与 {@code \}）。</p>
 */
public final class StubF2Policy {

    public static final String PROMPT_KEY = "f2-interpret";
    public static final String PROMPT_VERSION = "f2-interpret@v1";
    public static final String MODEL_ID = "stub-chat-v0";
    public static final String CONFIDENCE = "MEDIUM";

    /** 要求点数量上限（句子再多也只取前 12 段）。 */
    private static final int MAX_POINTS = 12;
    /** 保留句子的最小长度。 */
    private static final int MIN_SENTENCE_CHARS = 6;
    private static final int SUMMARY_MAX_CHARS = 120;
    private static final int TEXT_MAX_CHARS = 200;

    private StubF2Policy() {
    }

    /**
     * 输入 {@link F2InterpretCommand}，输出 succeeded=true 的解读 JSON（结构见 prompts/f2-interpret/v1.md）。
     * 有/无档案输出可见差异（企业名/行业/设备词出现在 SITE/PERSON 与 responsibilities/uncertainties 中）。
     */
    public static String build(F2InterpretCommand command) {
        String clauseText = nz(command == null ? null : command.clauseText());
        String clauseTitle = nz(command == null ? null : command.clauseTitle());
        String standardNo = nz(command == null ? null : command.standardNo());
        String standardName = nz(command == null ? null : command.standardName());
        Profile profile = Profile.parse(nz(command == null ? null : command.profileSummary()));
        String linkedRules = nz(command == null ? null : command.linkedRulesSummary());

        StringBuilder sb = new StringBuilder(2048);
        String scope = "本条款适用于《" + standardName + "》（" + standardNo
                + "）所涉场所与作业活动；适用前提与限制以条款原文为准。";
        sb.append("{\"applicableScope\":\"").append(esc(scope))
                .append("\",\"requirementPoints\":");
        appendRequirementPoints(sb, clauseText, clauseTitle);
        sb.append(",\"checklist\":");
        appendChecklist(sb, profile);
        sb.append(",\"commonIssues\":");
        appendCommonIssues(sb, linkedRules);
        sb.append(",\"responsibilities\":");
        appendResponsibilities(sb, profile);
        sb.append(",\"uncertainties\":");
        appendUncertainties(sb, profile);
        sb.append('}');
        return sb.toString();
    }

    // ------------------------------------------------------------------ 要求点

    /** 按句子拆分条款原文生成 ORIGINAL 点（quote=句子原文子串），前 2 段后追加 1 条 INFERENCE 点。 */
    private static void appendRequirementPoints(StringBuilder sb, String clauseText, String clauseTitle) {
        List<String> sentences = splitSentences(clauseText);
        if (sentences.isEmpty() && clauseText.strip().length() >= MIN_SENTENCE_CHARS) {
            sentences = List.of(clauseText.strip());
        }
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < sentences.size() && i < MAX_POINTS; i++) {
            String sentence = sentences.get(i);
            parts.add("{\"text\":\"" + esc("要求点" + (i + 1) + "：" + sentence)
                    + "\",\"sourceLabel\":\"ORIGINAL\",\"quote\":\"" + esc(sentence) + "\"}");
        }
        // INFERENCE 推演点：固定插在前 2 个 ORIGINAL 点之后（不足 2 段则追加在末尾）
        String inference = "结合条款标题推导的管理性要求（推演）：围绕“" + clauseTitle + "”建立检查与记录闭环";
        int insertAt = Math.min(2, parts.size());
        parts.add(insertAt, "{\"text\":\"" + esc(inference) + "\",\"sourceLabel\":\"INFERENCE\",\"quote\":null}");
        sb.append('[').append(String.join(",", parts)).append(']');
    }

    /** 句子拆分：按 。；;！？!?\n 切分，trim 后长度 ≥6 保留，最多 12 段。 */
    static List<String> splitSentences(String clauseText) {
        List<String> result = new ArrayList<>();
        if (clauseText == null || clauseText.isBlank()) {
            return result;
        }
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < clauseText.length(); i++) {
            char c = clauseText.charAt(i);
            if (c == '。' || c == '；' || c == ';' || c == '！' || c == '!' || c == '？' || c == '?' || c == '\n') {
                addSentence(result, current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        addSentence(result, current.toString());
        return result;
    }

    private static void addSentence(List<String> result, String raw) {
        String sentence = raw.strip();
        if (sentence.length() >= MIN_SENTENCE_CHARS && result.size() < MAX_POINTS) {
            result.add(sentence);
        }
    }

    // ------------------------------------------------------------------ 核查清单

    /** 固定 3 条（资料/现场/人员）；有档案且含设备信息时 SITE 条目引用档案中的企业名/行业/设备词。 */
    private static void appendChecklist(StringBuilder sb, Profile profile) {
        String firstEquipment = profile.firstEquipment();
        List<String> items = new ArrayList<>();
        // DOCUMENT
        items.add(item("DOCUMENT", "相关管理制度与台账",
                "查阅与条款相关的管理制度、检查记录与台账", "制度文本、检查记录、台账截图",
                "制度是否覆盖条款要求的检查周期与项目，记录是否完整可追溯", "抽查最近两次检查记录与对应台账"));
        if (profile.hasEquipment()) {
            // SITE：对象为现场设备与作业区域，动作含“对照企业档案核查”，判定引用企业名/行业/设备词
            items.add(item("SITE", "现场设备与作业区域",
                    "对照企业档案核查现场" + firstEquipment + "的配置与状态", "现场照片、设备铭牌与标识",
                    "现场" + firstEquipment + "的配置与状态符合条款要求，与" + profile.company() + "（"
                            + profile.industry() + "）档案描述一致", "按区域抽取典型设备与作业点"));
        } else {
            items.add(item("SITE", "现场设施与作业环境",
                    "对照条款要求逐项查看现场设施状态", "现场照片与标识",
                    "现场状态满足条款原文要求且与台账记录一致", "按区域抽取典型作业点"));
        }
        if (profile.hasAny()) {
            // PERSON：判定/动作引用企业名与岗位词（保证换档案输出可见差异）
            items.add(item("PERSON", "相关岗位人员",
                    "访谈" + profile.firstPost() + "等岗位人员并抽查其检查记录", "访谈记录、检查记录",
                    "相关岗位人员了解" + profile.company() + "（" + profile.industry() + "）对本条款的执行要求并留存记录",
                    "抽查不同班次人员的执行记录"));
        } else {
            items.add(item("PERSON", "相关岗位人员",
                    "访谈相关岗位人员并抽查其检查记录", "访谈记录、检查记录",
                    "岗位人员了解本条款要求并按周期执行检查", "抽查不同班次人员的执行记录"));
        }
        sb.append('[').append(String.join(",", items)).append(']');
    }

    // ------------------------------------------------------------------ 高频问题与误区

    /** 有关联规则 → 1 条 RULE_KB（来源：关联规则）；再加 2 条 AI_INFERENCE。 */
    private static void appendCommonIssues(StringBuilder sb, String linkedRulesSummary) {
        List<String> items = new ArrayList<>();
        if (!linkedRulesSummary.isBlank()) {
            String text = truncate(linkedRulesSummary, SUMMARY_MAX_CHARS) + "（来源：关联规则）";
            items.add("{\"text\":\"" + esc(text) + "\",\"source\":\"RULE_KB\",\"ruleCode\":null}");
        }
        items.add("{\"text\":\"" + esc("未建立或未执行周期性检查记录") + "\",\"source\":\"AI_INFERENCE\",\"ruleCode\":null}");
        items.add("{\"text\":\"" + esc("现场状态与台账记录不一致") + "\",\"source\":\"AI_INFERENCE\",\"ruleCode\":null}");
        sb.append('[').append(String.join(",", items)).append(']');
    }

    // ------------------------------------------------------------------ 责任角色建议

    /** 2 条固定角色；有档案时 reason 引用行业/设备词，无档案时明确“通用职能建议，未结合企业档案”。 */
    private static void appendResponsibilities(StringBuilder sb, Profile profile) {
        List<String> items = new ArrayList<>();
        if (profile.hasAny()) {
            items.add(role("安全管理部门", "结合" + profile.industry() + "业态，牵头组织检查与记录管理"));
            items.add(role("设备/现场作业部门", "负责现场" + profile.firstEquipment() + "的日常检查与维护执行"));
        } else {
            items.add(role("安全管理部门", "通用职能建议，未结合企业档案"));
            items.add(role("设备/现场作业部门", "通用职能建议，未结合企业档案"));
        }
        sb.append('[').append(String.join(",", items)).append(']');
    }

    // ------------------------------------------------------------------ 待补充信息

    /** 有档案 → 确认企业制度覆盖与设备配置；无档案 → 明确“通用版”并提示需补充的信息。 */
    private static void appendUncertainties(StringBuilder sb, Profile profile) {
        List<String> values = new ArrayList<>();
        if (profile.hasAny()) {
            values.add("需确认" + profile.company() + "现行制度/预案是否覆盖本条款要求");
            values.add("需确认相关设备/场所的实际配置与数量");
        } else {
            values.add("未提供企业档案，本次为通用版解读");
            values.add("需补充行业、业态、设备与岗位信息以细化核查重点");
        }
        StringBuilder array = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                array.append(',');
            }
            array.append('"').append(esc(values.get(i))).append('"');
        }
        sb.append(array).append(']');
    }

    // ------------------------------------------------------------------ 档案摘要解析

    /**
     * 从 profileSummary（“企业/场站：X；行业：Y；业态：Z；设备：W；岗位：P”）中提取档案信息。
     * 解析不出任何字段视为无档案（generic 分支）。
     */
    private record Profile(String company, String industry, List<String> equipments, List<String> posts) {

        static Profile parse(String profileSummary) {
            Map<String, String> fields = new LinkedHashMap<>();
            if (profileSummary != null && !profileSummary.isBlank()) {
                for (String part : profileSummary.split("；")) {
                    int sep = part.indexOf('：');
                    if (sep > 0) {
                        fields.putIfAbsent(part.substring(0, sep).strip(), part.substring(sep + 1).strip());
                    }
                }
            }
            String company = fields.getOrDefault("企业/场站", "");
            String industry = fields.getOrDefault("行业", "");
            List<String> equipments = splitWords(fields.getOrDefault("设备", ""));
            List<String> posts = splitWords(fields.getOrDefault("岗位", ""));
            return new Profile(company, industry, equipments, posts);
        }

        boolean hasAny() {
            return !company.isBlank() || !industry.isBlank();
        }

        boolean hasEquipment() {
            return !equipments.isEmpty();
        }

        String firstEquipment() {
            return equipments.isEmpty() ? "相关设备" : equipments.get(0);
        }

        String firstPost() {
            return posts.isEmpty() ? "相关岗位" : posts.get(0);
        }

        private static List<String> splitWords(String raw) {
            List<String> words = new ArrayList<>();
            if (raw != null && !raw.isBlank()) {
                for (String word : raw.split("[、,，]")) {
                    String w = word.strip();
                    if (!w.isEmpty()) {
                        words.add(w);
                    }
                }
            }
            return words;
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static String item(String type, String object, String action, String evidence, String judgment,
                               String sampling) {
        return "{\"type\":\"" + type + "\",\"object\":\"" + esc(truncate(object, TEXT_MAX_CHARS))
                + "\",\"action\":\"" + esc(truncate(action, TEXT_MAX_CHARS))
                + "\",\"evidence\":\"" + esc(truncate(evidence, TEXT_MAX_CHARS))
                + "\",\"judgment\":\"" + esc(truncate(judgment, TEXT_MAX_CHARS))
                + "\",\"sampling\":\"" + esc(truncate(sampling, TEXT_MAX_CHARS)) + "\"}";
    }

    private static String role(String role, String reason) {
        return "{\"role\":\"" + esc(role) + "\",\"reason\":\"" + esc(truncate(reason, TEXT_MAX_CHARS)) + "\"}";
    }

    /** JSON 字符串转义：反斜杠、双引号与控制字符。 */
    static String esc(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String truncate(String value, int maxChars) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
