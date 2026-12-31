package com.sae.ai.app;

import com.sae.ai.api.F3ExtractCommand;
import com.sae.ai.api.F3ExtractResult;
import com.sae.ai.api.F3FollowUp;
import com.sae.ai.api.F3Slot;
import com.sae.ai.domain.MarkdownPromptTemplates;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * STUB 模式的 F3 六要素抽取确定性策略（无模型调用、无随机）；核心是“宁缺勿编”：
 * 只抽取输入中明确出现的内容，模糊词一律不具体化、转为追问（m5-spec §A4）。
 *
 * <p>关键正则与词表：</p>
 * <ul>
 *   <li>数量：{@code ([0-9]+|[零一二两三四五六七八九十]+)\s*(具|个|处|项|次|人|台|块|根)}，中文数字映射，
 *       单位映射 具/个/台/块/根/项→PER_ITEM、处→PER_PLACE、次→PER_TIME、人→PER_PERSON；</li>
 *   <li>完整日期：{@code \d{4}[-/年.]\s*\d{1,2}[-/月.]\s*\d{1,2}日?} → ISO 日期、explicit=true；
 *       模糊时间词（今天|昨天|前天|最近|好久|上个月|此前|长期未）→ 不填值，生成 time 追问（DATE，required）；</li>
 *   <li>设备词表：风机|机舱|齿轮箱|塔筒|升压站|箱变|灭火器|压力表|安全帽|爬梯|消防栓|应急照明；
 *       场站词表：风电场|场站|站房|升压站|机舱|塔底；</li>
 *   <li>岗位词表：运维|检修|安全员|值班员|负责人|外包|承包商（非必填，缺时不追问）；</li>
 *   <li>风险词表：坠落|火灾|爆炸|触电|伤害|超压|泄漏|失效（非必填）。</li>
 * </ul>
 *
 * <p>与 {@link StubRerankPolicy} 同理放在 {@code ai.app}：入参/出参是 {@code com.sae.ai.api} 契约类型，
 * 本类仍是纯 Java（无 Spring/IO/随机），可独立单测。</p>
 */
public final class StubF3ExtractPolicy {

    public static final String PROMPT_KEY = MarkdownPromptTemplates.F3_EXTRACT_KEY;
    public static final String PROMPT_VERSION = MarkdownPromptTemplates.F3_EXTRACT_VERSION;
    public static final String MODEL_ID = StubRerankPolicy.MODEL_ID;

    // 六要素槽位中文标签（与 IssueDto 的 label 映射一致）
    static final Map<String, String> LABELS = Map.of(
            "time", "时间",
            "location", "地点·设备",
            "object", "对象·数量",
            "quantity", "数量",
            "personnel", "人员·岗位",
            "defect", "事项·缺陷",
            "risk", "风险·后果");

    /** 数量正则（阿拉伯数字或中文数字 + 计量单位）。 */
    static final Pattern QUANTITY_PATTERN =
            Pattern.compile("([0-9]+|[零一二两三四五六七八九十]+)\\s*(具|个|处|项|次|人|台|块|根)");
    /** 完整日期正则。 */
    static final Pattern FULL_DATE_PATTERN =
            Pattern.compile("(\\d{4})[-/年.]\\s*(\\d{1,2})[-/月.]\\s*(\\d{1,2})日?");
    /** 模糊时间词（不得具体化，转追问）。 */
    static final Pattern VAGUE_TIME_PATTERN =
            Pattern.compile("今天|昨天|前天|最近|好久|上个月|此前|长期未");
    /** 设备词表（命中 → object/location 候选）。 */
    static final String[] DEVICE_WORDS = {
            "风机", "机舱", "齿轮箱", "塔筒", "升压站", "箱变", "灭火器", "压力表",
            "安全帽", "爬梯", "消防栓", "应急照明"};
    /** 场站词表（设备词之后补充匹配 location）。 */
    static final String[] SITE_WORDS = {"风电场", "场站", "站房", "升压站", "机舱", "塔底"};
    /** 岗位词表（非必填）。 */
    static final String[] PERSONNEL_WORDS = {"运维", "检修", "安全员", "值班员", "负责人", "外包", "承包商"};
    /** 风险词表（非必填）。 */
    static final String[] RISK_WORDS = {"坠落", "火灾", "爆炸", "触电", "伤害", "超压", "泄漏", "失效"};

    /** 中文数字 → 阿拉伯数字。 */
    private static final Map<String, Integer> CN_NUMBERS = Map.ofEntries(
            Map.entry("零", 0), Map.entry("一", 1), Map.entry("二", 2), Map.entry("两", 2),
            Map.entry("三", 3), Map.entry("四", 4), Map.entry("五", 5), Map.entry("六", 6),
            Map.entry("七", 7), Map.entry("八", 8), Map.entry("九", 9));
    private static final int DEFECT_MAX_CHARS = 120;

    /** 输入 {@link F3ExtractCommand}，输出 succeeded=true 的 {@link F3ExtractResult}（确定性）。 */
    public F3ExtractResult extract(F3ExtractCommand command) {
        String input = command == null || command.inputText() == null ? "" : command.inputText().strip();
        List<F3Slot> slots = new ArrayList<>();
        List<F3FollowUp> followups = new ArrayList<>();
        Set<String> placeholders = new LinkedHashSet<>();

        // ---- time：完整日期才填值；模糊词 → 追问（DATE，required）
        String timeValue = null;
        String timeEvidence = null;
        Matcher date = FULL_DATE_PATTERN.matcher(input);
        if (date.find()) {
            timeValue = "%s-%02d-%02d".formatted(date.group(1), Integer.parseInt(date.group(2)),
                    Integer.parseInt(date.group(3)));
            timeEvidence = date.group().strip();
        }
        boolean vagueTime = VAGUE_TIME_PATTERN.matcher(input).find();
        if (timeValue != null) {
            slots.add(new F3Slot("time", LABELS.get("time"), timeValue, null, "USER_INPUT", true, timeEvidence));
        } else {
            String why = vagueTime
                    ? "输入仅出现模糊时间表述，需具体日期"
                    : "输入未出现明确的检查/发现时间";
            followups.add(new F3FollowUp("time", LABELS.get("time"), why, "DATE", true, null));
            placeholders.add(placeholder("time"));
        }

        // ---- quantity：数量正则；无 → 追问（NUMBER，required）
        String quantityValue = null;
        String quantityUnit = null;
        String quantityEvidence = null;
        Matcher qty = QUANTITY_PATTERN.matcher(input);
        if (qty.find()) {
            quantityValue = String.valueOf(parseNumber(qty.group(1)));
            quantityUnit = mapUnit(qty.group(2));
            quantityEvidence = qty.group().strip();
            slots.add(new F3Slot("quantity", LABELS.get("quantity"), quantityValue, quantityUnit,
                    "USER_INPUT", true, quantityEvidence));
        } else {
            followups.add(new F3FollowUp("quantity", LABELS.get("quantity"),
                    "输入未出现明确数量，需补充数量与单位", "NUMBER", true, null));
            placeholders.add(placeholder("quantity"));
        }

        // ---- location / object：设备词表优先，场站词表补充
        String deviceHit = firstHit(input, DEVICE_WORDS);
        String siteHit = firstHit(input, SITE_WORDS);
        String locationValue = deviceHit != null ? deviceHit : siteHit;
        if (locationValue != null) {
            slots.add(new F3Slot("location", LABELS.get("location"), locationValue, null,
                    "USER_INPUT", true, locationValue));
        } else {
            followups.add(new F3FollowUp("location", LABELS.get("location"),
                    "输入未出现明确的地点或设备，需补充位置信息", "TEXT", true, null));
            placeholders.add(placeholder("location"));
        }
        String objectValue = deviceHit;
        if (objectValue != null) {
            slots.add(new F3Slot("object", LABELS.get("object"), objectValue, null, "USER_INPUT", true, objectValue));
        } else {
            followups.add(new F3FollowUp("object", LABELS.get("object"),
                    "输入未出现明确的涉事对象，需补充对象名称", "TEXT", true, null));
            placeholders.add(placeholder("object"));
        }

        // ---- personnel：岗位词表命中才填；缺时不追问（非必填）
        String personnelHit = firstHit(input, PERSONNEL_WORDS);
        if (personnelHit != null) {
            slots.add(new F3Slot("personnel", LABELS.get("personnel"), personnelHit, null,
                    "USER_INPUT", true, personnelHit));
        }

        // ---- defect：去掉日期/数量短语后的剩余主干（截断 120 字）
        String defect = defectTrunk(input);
        if (!defect.isEmpty()) {
            slots.add(new F3Slot("defect", LABELS.get("defect"), defect, null, "USER_INPUT", true, defect));
        } else {
            followups.add(new F3FollowUp("defect", LABELS.get("defect"),
                    "输入未描述具体缺陷事项，请补充发生了什么问题", "TEXT", true, null));
            placeholders.add(placeholder("defect"));
        }

        // ---- risk：风险词表命中才填；缺时追问（TEXT，required=false）
        String riskHit = firstHit(input, RISK_WORDS);
        if (riskHit != null) {
            slots.add(new F3Slot("risk", LABELS.get("risk"), riskHit, null, "USER_INPUT", true, riskHit));
        } else {
            followups.add(new F3FollowUp("risk", LABELS.get("risk"),
                    "输入未描述潜在风险后果（可选，帮助评定严重程度）", "TEXT", false, null));
        }

        // ---- confidence：explicit 槽 ≥3 → MEDIUM，否则 LOW
        int explicitCount = 0;
        for (F3Slot slot : slots) {
            if (slot.explicit()) {
                explicitCount++;
            }
        }
        String confidence = explicitCount >= 3 ? "MEDIUM" : "LOW";

        return new F3ExtractResult(true, null, PROMPT_KEY, PROMPT_VERSION, MODEL_ID,
                List.copyOf(slots), List.copyOf(followups), List.copyOf(placeholders), confidence,
                List.of(), null, 0, 0, 0L, false);
    }

    /** 生成缺失槽的占位符（【待补充：<label>】）。 */
    static String placeholder(String key) {
        return "【待补充：" + LABELS.getOrDefault(key, key) + "】";
    }

    /** 词表第一个命中词（null=无命中）。 */
    private static String firstHit(String input, String[] words) {
        for (String word : words) {
            if (input.contains(word)) {
                return word;
            }
        }
        return null;
    }

    /** 中文/阿拉伯数字 → int（支持“十”组合，如 十五=15、二十=20）。 */
    static int parseNumber(String raw) {
        String text = raw.strip();
        if (text.matches("[0-9]+")) {
            return Integer.parseInt(text);
        }
        // 纯中文数字：逐位映射 + “十”进位（口语场景只出现 ≤99 的简单组合）
        if ("十".equals(text)) {
            return 10;
        }
        int tenIndex = text.indexOf('十');
        if (tenIndex < 0) {
            Integer value = CN_NUMBERS.get(text);
            return value != null ? value : 0;
        }
        int tens = tenIndex == 0 ? 1 : CN_NUMBERS.getOrDefault(text.substring(0, tenIndex), 1);
        int ones = tenIndex == text.length() - 1 ? 0 : CN_NUMBERS.getOrDefault(text.substring(tenIndex + 1), 0);
        return tens * 10 + ones;
    }

    /** 计量单位 → 计分单位枚举值。 */
    static String mapUnit(String chineseUnit) {
        return switch (chineseUnit) {
            case "处" -> "PER_PLACE";
            case "次" -> "PER_TIME";
            case "人" -> "PER_PERSON";
            default -> "PER_ITEM"; // 具/个/台/块/根/项
        };
    }

    /** 缺陷主干：去掉完整日期与数量短语后的剩余描述（截断 120 字；去掉标点与首尾停用词）。 */
    private static String defectTrunk(String input) {
        StringBuilder sb = new StringBuilder(input);
        Matcher d = FULL_DATE_PATTERN.matcher(sb);
        while (d.find()) {
            sb.replace(d.start(), d.end(), " ");
            d = FULL_DATE_PATTERN.matcher(sb);
        }
        Matcher q = QUANTITY_PATTERN.matcher(sb);
        while (q.find()) {
            sb.replace(q.start(), q.end(), " ");
            q = QUANTITY_PATTERN.matcher(sb);
        }
        String trunk = sb.toString().replaceAll("[\\s，。；、！？!?,.;]+", " ").strip();
        // 去掉常见口语开头
        trunk = trunk.replaceFirst("^(发现|检查发现|现场|在|巡检时|检查时)+", "").strip();
        if (trunk.isEmpty()) {
            return "";
        }
        return trunk.length() <= DEFECT_MAX_CHARS ? trunk : trunk.substring(0, DEFECT_MAX_CHARS);
    }
}
