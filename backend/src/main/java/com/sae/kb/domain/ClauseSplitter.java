package com.sae.kb.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 条款初切（纯 Java，无 Spring/IO）：把 PDF/DOCX 抽取出的全文按“条款起始行”切成 {@link ParsedClause} 列表。
 *
 * <p>识别口径（契约 §4.3）：</p>
 * <ul>
 *   <li>“第X条”形式（中文数字或阿拉伯数字，行首去空白后匹配，条后可跟空白/顿号/点/冒号或行尾）；</li>
 *   <li>多级编号“5.2.1”形式（1–3 个点，段数即层级取 min(3, 段数)）；排除明显不是条款的行：编号后紧跟
 *       %、号、年、月、日、元、m、kW 等单位，或整行以“表/图/注/附录/参考文献”开头，或首段不在 1..99、后续段不在 1..9；</li>
 *   <li>同一条款从起始行开头到下一处起始行之前（去尾部空白）为 textContent（逐字包含标题行）；</li>
 *   <li>强制属性用关键词启发式推断（见 {@link #inferMandatory(String)}）；</li>
 *   <li>锚点按页拆分：跨度与每页文本区间求交，每页一个 anchor（页内 0 基偏移，end 开区间）；</li>
 *   <li>单条款正文上限 20000 字（超出截断），条款数上限 2000（超出忽略）。</li>
 * </ul>
 */
public final class ClauseSplitter {

    public static final int MAX_CLAUSES = 2000;
    public static final int MAX_TEXT_LENGTH = 20000;
    public static final int MAX_TITLE_LENGTH = 200;

    /** “第X条”起始行：条后允许空白/顿号/点/冒号或行尾（匹配后把分隔符去掉）。 */
    private static final Pattern ARTICLE_PATTERN = Pattern.compile("^第[一二三四五六七八九十百千零〇两\\d]+条(?:[\\s、.．:：]|$)");

    /** 多级编号起始行：编号后必须是行尾或空白/顿号/点/全角点。 */
    private static final Pattern NUMBER_HEAD_PATTERN = Pattern.compile("^(\\d+(?:\\.\\d+){1,3})(?=$|[\\s、.．])");

    /** 整行以这些词开头时不是条款（表题/图题/注释/附录/参考文献）。 */
    private static final String[] NON_CLAUSE_PREFIXES = {"表", "图", "注", "附录", "参考文献"};

    /** 编号后紧跟这些字符说明是数量/单位而不是条款号。 */
    private static final String UNIT_CHARS = "%号年月日元";

    /** 剩余文本以此类单位开头时不是标题（如 “4.1 m/s”“4.1 kW”）。 */
    private static final String[] UNIT_PREFIXES = {
            "m/", "m ", "m，", "m,", "m。", "kW", "MW", "km", "kg", "mm", "cm", "kV", "MPa", "℃", "°C"};

    /** 剩余文本本身就是这些单位词时也不是标题（如 “4.1 m”）。 */
    private static final String[] UNIT_WORDS = {"m", "kW", "MW", "km", "kg", "mm", "cm", "kV", "MPa"};

    private ClauseSplitter() {
    }

    /** 起始行标记（lineStart 为行首在 fullText 中的偏移）。 */
    private record StartMark(int lineStart, String clauseNo, String title) {
    }

    /**
     * 按条款起始行切分全文；没有任何起始行时返回空列表（由上层报 SAE-KB-2004 “未识别到条款结构”）。
     *
     * @param doc    抽取后的文档（fullText + 分页区间）
     * @param fileId 源文件 id 的字符串形式（写入 anchors；可为 null）
     */
    public static List<ParsedClause> split(ParsedDocument doc, String fileId) {
        if (doc == null || doc.fullText() == null || doc.fullText().isBlank()) {
            return List.of();
        }
        String fullText = doc.fullText();
        List<StartMark> marks = findStartMarks(fullText);
        if (marks.isEmpty()) {
            return List.of();
        }
        List<ParsedClause> clauses = new ArrayList<>();
        for (int i = 0; i < marks.size() && clauses.size() < MAX_CLAUSES; i++) {
            StartMark mark = marks.get(i);
            int start = mark.lineStart();
            int nextStart = i + 1 < marks.size() ? marks.get(i + 1).lineStart() : fullText.length();
            int contentEnd = nextStart;
            while (contentEnd > start && Character.isWhitespace(fullText.charAt(contentEnd - 1))) {
                contentEnd--;
            }
            if (contentEnd <= start) {
                continue;
            }
            int limitEnd = Math.min(contentEnd, start + MAX_TEXT_LENGTH);
            String textContent = fullText.substring(start, limitEnd);
            List<Anchor> anchors = buildAnchors(doc, mark.clauseNo(), start, contentEnd, fileId);
            clauses.add(new ParsedClause(
                    mark.clauseNo(),
                    mark.title(),
                    textContent,
                    clauses.size() + 1,
                    inferMandatory(textContent),
                    anchors,
                    start,
                    start + textContent.length()));
        }
        return clauses;
    }

    /** 逐行扫描，找出所有条款起始行（行首偏移 + 条款号 + 标题）。 */
    private static List<StartMark> findStartMarks(String fullText) {
        List<StartMark> marks = new ArrayList<>();
        int n = fullText.length();
        int lineStart = 0;
        while (lineStart <= n) {
            int nl = fullText.indexOf('\n', lineStart);
            int lineEnd = nl < 0 ? n : nl;
            if (lineEnd > lineStart) {
                StartMark mark = matchLine(fullText, lineStart, lineEnd);
                if (mark != null) {
                    marks.add(mark);
                }
            }
            if (nl < 0) {
                break;
            }
            lineStart = nl + 1;
        }
        return marks;
    }

    /** 尝试把一行识别为条款起始行；不是则返回 null。 */
    private static StartMark matchLine(String fullText, int lineStart, int lineEnd) {
        int lead = lineStart;
        while (lead < lineEnd && Character.isWhitespace(fullText.charAt(lead))) {
            lead++;
        }
        if (lead >= lineEnd) {
            return null;
        }
        String stripped = fullText.substring(lead, lineEnd);
        for (String prefix : NON_CLAUSE_PREFIXES) {
            if (stripped.startsWith(prefix)) {
                return null;
            }
        }
        // ① “第X条”
        Matcher article = ARTICLE_PATTERN.matcher(stripped);
        if (article.find()) {
            String matched = article.group();
            int end = matched.length();
            if (!matched.endsWith("条")) {
                end--; // 去掉条后的单个分隔符
            }
            String clauseNo = matched.substring(0, end);
            String rest = stripped.substring(matched.length()).trim();
            return new StartMark(lineStart, clauseNo, truncateTitle(rest));
        }
        // ② 多级编号 “5.2.1”
        Matcher numberHead = NUMBER_HEAD_PATTERN.matcher(stripped);
        if (!numberHead.lookingAt()) {
            return null;
        }
        String number = numberHead.group(1);
        if (!validSegmentRanges(number)) {
            return null;
        }
        int afterNumber = numberHead.end();
        if (afterNumber < stripped.length() && UNIT_CHARS.indexOf(stripped.charAt(afterNumber)) >= 0) {
            return null;
        }
        String rest = stripped.substring(afterNumber);
        // 去掉编号后的分隔符（空白、顿号、点）
        int cut = 0;
        while (cut < rest.length() && isSeparator(rest.charAt(cut))) {
            cut++;
        }
        rest = rest.substring(cut).trim();
        if (rest.isEmpty()) {
            return new StartMark(lineStart, number, "");
        }
        char first = rest.charAt(0);
        if (UNIT_CHARS.indexOf(first) >= 0) {
            return null;
        }
        for (String prefix : UNIT_PREFIXES) {
            if (rest.startsWith(prefix)) {
                return null;
            }
        }
        for (String unit : UNIT_WORDS) {
            if (rest.equals(unit)) {
                return null;
            }
        }
        return new StartMark(lineStart, number, truncateTitle(rest));
    }

    private static boolean isSeparator(char c) {
        return Character.isWhitespace(c) || c == '、' || c == '.' || c == '．';
    }

    /** 编号段范围校验：首段 1..99，后续段 1..9；4 位且 ≥1900 的纯年份（无后续段）本身就不满足 “至少两个段”。 */
    private static boolean validSegmentRanges(String number) {
        String[] parts = number.split("\\.");
        if (parts.length < 2 || parts.length > 4) {
            return false;
        }
        int first = parseIntSafe(parts[0]);
        if (first < 1 || first > 99) {
            return false;
        }
        for (int i = 1; i < parts.length; i++) {
            int seg = parseIntSafe(parts[i]);
            if (seg < 1 || seg > 9) {
                return false;
            }
        }
        return true;
    }

    private static int parseIntSafe(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static String truncateTitle(String title) {
        if (title == null) {
            return "";
        }
        String trimmed = title.trim();
        return trimmed.length() <= MAX_TITLE_LENGTH ? trimmed : trimmed.substring(0, MAX_TITLE_LENGTH);
    }

    /**
     * 强制属性启发式：含 严禁/不得/必须/应当/应 → MANDATORY；否则含 宜/可 → RECOMMENDED；否则 UNSPECIFIED。
     */
    public static Mandatory inferMandatory(String textContent) {
        if (textContent == null) {
            return Mandatory.UNSPECIFIED;
        }
        if (textContent.contains("严禁") || textContent.contains("不得") || textContent.contains("必须")
                || textContent.contains("应当") || textContent.contains("应")) {
            return Mandatory.MANDATORY;
        }
        if (textContent.contains("宜") || textContent.contains("可")) {
            return Mandatory.RECOMMENDED;
        }
        return Mandatory.UNSPECIFIED;
    }

    /** 按页拆分锚点：条款跨度 [start, end) 与每个页区间求交，非空交集即一个 anchor（页内 0 基偏移）。 */
    private static List<Anchor> buildAnchors(ParsedDocument doc, String clauseNo, int start, int end, String fileId) {
        List<Anchor> anchors = new ArrayList<>();
        List<ParsedPage> pages = doc.pages();
        if (pages == null || pages.isEmpty()) {
            anchors.add(new Anchor(1, start, end, clauseNo, fileId));
            return anchors;
        }
        for (ParsedPage page : pages) {
            int pageStart = page.charStartInDoc();
            int pageEnd = pageStart + page.text().length();
            int s = Math.max(start, pageStart);
            int e = Math.min(end, pageEnd);
            if (e > s) {
                anchors.add(new Anchor(page.pageNo(), s - pageStart, e - pageStart, clauseNo, fileId));
            }
        }
        if (anchors.isEmpty()) {
            // 理论上不会发生（跨度来自 fullText，页区间覆盖全文）；兜底给一个全文锚点
            anchors.add(new Anchor(1, start, end, clauseNo, fileId));
        }
        return anchors;
    }
}
