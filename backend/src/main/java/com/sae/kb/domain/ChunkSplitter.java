package com.sae.kb.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * 切片器（纯 Java）：把一条条款的正文切成 1..n 个 {@link ChunkDraft}（发布与重建切片共用同一套规则）。
 *
 * <p>口径（契约 §4.3、V4 迁移注释）：</p>
 * <ul>
 *   <li>以条款为最小单元，不跨条款合并；正文去空白后为空 → 返回空列表；</li>
 *   <li>{@code textContent.length() <= 300} → 整条 1 个 chunk（偏移 0..len，不 trim）；</li>
 *   <li>&gt; 300：按换行拆分为段（保留每段在原串中的起止偏移，空白行丢弃）；单段 &gt; 600 时按 600 硬切
 *       （尽量落在 560–600 内最后一个 {@code 。；;！？} 之后）；</li>
 *   <li>贪心打包：当前包长度 &lt; 200 继续并入下一段（并入后 &gt; 600 则另起一包）；当前包 ≥ 200 后遇到正常段另起一包；
 *       长度 &lt; 30 的零散段优先并入当前包（放不下再作为下一包的开头）；</li>
 *   <li>{@code content = textContent.substring(charStart, charEnd)}（偏移精确、不 trim），空包丢弃；</li>
 *   <li>{@code tokenCount = content.length()}（近似字符数，只用于统计，不是精确 tokenizer 计数）。</li>
 * </ul>
 */
public final class ChunkSplitter {

    /** 单块上限（硬上限）。 */
    public static final int HARD_MAX = 600;
    /** 目标区间下限：低于它继续并入下一段。 */
    public static final int TARGET_MIN = 200;
    /** 超过它视为零散段，优先并入相邻包。 */
    public static final int SCATTERED = 30;
    /** 不超过它整条作为一个 chunk。 */
    public static final int SINGLE_LIMIT = 300;
    /** 硬切时向前寻找句末标点的窗口起点。 */
    private static final int BREAK_SEARCH_START = 560;
    private static final String BREAK_CHARS = "。；;！？";

    private ChunkSplitter() {
    }

    /**
     * 切分一条条款。
     *
     * @param standardNo   标准编号（拼 embeddingText 前缀）
     * @param versionLabel 版本标识（当前仅占位，不进前缀）
     * @param clauseNo     条款号
     * @param title        条款标题（可空）
     * @param textContent  条款正文（原文逐字）
     * @param industryCode 适用行业（可空）
     * @param domainTags   领域标签（可空）
     * @return 切片草稿列表；正文为空白时返回空列表
     */
    public static List<ChunkDraft> split(String standardNo, String versionLabel, String clauseNo, String title,
                                         String textContent, String industryCode, List<String> domainTags) {
        if (textContent == null || textContent.isBlank()) {
            return List.of();
        }
        List<int[]> ranges;
        if (textContent.length() <= SINGLE_LIMIT) {
            ranges = List.of(new int[]{0, textContent.length()});
        } else {
            ranges = pack(piecesOf(textContent));
        }
        String prefix = embeddingPrefix(standardNo, clauseNo, title, industryCode, domainTags);
        List<ChunkDraft> drafts = new ArrayList<>();
        int chunkNo = 0;
        for (int[] range : ranges) {
            int start = range[0];
            int end = range[1];
            if (end <= start) {
                continue;
            }
            String content = textContent.substring(start, end);
            if (content.isBlank()) {
                continue;
            }
            chunkNo++;
            drafts.add(new ChunkDraft(chunkNo, content, start, end, content.length(), prefix + "\n" + content));
        }
        return drafts;
    }

    /** embeddingText 前缀：标准编号 + 条款号 + 标题 + [行业] + 领域:标签（仅用于向量化，不进引文）。 */
    static String embeddingPrefix(String standardNo, String clauseNo, String title, String industryCode,
                                  List<String> domainTags) {
        StringBuilder sb = new StringBuilder();
        sb.append(nullToEmpty(standardNo)).append(' ');
        sb.append(nullToEmpty(clauseNo)).append(' ');
        if (title != null && !title.isBlank()) {
            sb.append(title).append(' ');
        }
        if (industryCode != null && !industryCode.isBlank()) {
            sb.append('[').append(industryCode).append("] ");
        }
        sb.append("领域:");
        if (domainTags != null) {
            List<String> cleaned = new ArrayList<>();
            for (String tag : domainTags) {
                if (tag != null && !tag.isBlank()) {
                    cleaned.add(tag);
                }
            }
            sb.append(String.join("/", cleaned));
        }
        return sb.toString();
    }

    /** 把文本拆成“段/切块”列表（每项为原串中的 [start, end) 区间，不含换行与空白行）。 */
    private static List<int[]> piecesOf(String text) {
        List<int[]> pieces = new ArrayList<>();
        int n = text.length();
        int start = 0;
        while (start <= n) {
            int nl = text.indexOf('\n', start);
            int end = nl < 0 ? n : nl;
            if (end > start && !text.substring(start, end).isBlank()) {
                if (end - start <= HARD_MAX) {
                    pieces.add(new int[]{start, end});
                } else {
                    hardSplit(text, start, end, pieces);
                }
            }
            if (nl < 0) {
                break;
            }
            start = nl + 1;
        }
        return pieces;
    }

    /** 超长段按 600 硬切：切点尽量落在 [pos+560, pos+600) 内最后一个句末标点之后，否则直接 pos+600。 */
    private static void hardSplit(String text, int start, int end, List<int[]> out) {
        int pos = start;
        while (end - pos > HARD_MAX) {
            int cut = findBreak(text, pos + BREAK_SEARCH_START, Math.min(pos + HARD_MAX, end));
            if (cut < 0) {
                cut = pos + HARD_MAX;
            }
            out.add(new int[]{pos, cut});
            pos = cut;
        }
        if (end > pos) {
            out.add(new int[]{pos, end});
        }
    }

    /**
     * 在 [from, to) 内找最后一个句末标点，返回其下标 +1（即切点）；找不到返回 -1。
     */
    private static int findBreak(String text, int from, int to) {
        for (int i = to - 1; i >= from; i--) {
            if (BREAK_CHARS.indexOf(text.charAt(i)) >= 0) {
                return i + 1;
            }
        }
        return -1;
    }

    /** 贪心打包：返回各个 chunk 在原串中的 [start, end) 区间（区间内包含段间换行）。 */
    private static List<int[]> pack(List<int[]> pieces) {
        List<int[]> out = new ArrayList<>();
        if (pieces.isEmpty()) {
            return out;
        }
        int curStart = -1;
        int curEnd = -1;
        for (int[] piece : pieces) {
            int pStart = piece[0];
            int pEnd = piece[1];
            int pLen = pEnd - pStart;
            if (curStart < 0) {
                curStart = pStart;
                curEnd = pEnd;
                continue;
            }
            int mergedLen = pEnd - curStart;
            boolean scattered = pLen < SCATTERED;
            if (scattered && mergedLen <= HARD_MAX) {
                // 零散段优先并入当前包
                curEnd = pEnd;
                continue;
            }
            if (!scattered && (curEnd - curStart) < TARGET_MIN && mergedLen <= HARD_MAX) {
                // 当前包还不够 200 字，继续并入下一段（并入后不超 600）
                curEnd = pEnd;
                continue;
            }
            out.add(new int[]{curStart, curEnd});
            curStart = pStart;
            curEnd = pEnd;
        }
        if (curStart >= 0) {
            out.add(new int[]{curStart, curEnd});
        }
        return out;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
