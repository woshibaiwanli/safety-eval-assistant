package com.sae.retrieval.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 查询归一化（纯 Java，确定性）：只做“拆词 + 术语扩展 + bigram”，不改写用户原始 query。
 *
 * <p>步骤：</p>
 * <ol>
 *   <li>NFKC 归一（含全角 → 半角）+ lowercase；保留 {@code [a-z0-9\u4e00-\u9fff/_\-.]}，其余字符替换为空格，按空白切 token；</li>
 *   <li>token 含数字且含 {@code -} 或 {@code /}（如 {@code syn-lxfd-04-001}、{@code gb/t-50444-2008}）→ 记入
 *       matchedClauseNos 并整体加入 terms（不拆 bigram）；</li>
 *   <li>含 CJK 的 token：对每个连续 CJK 段 —— ① 段内包含术语表词/别名（子串匹配，长度 ≥2）→ 记入 matchedGlossaryTerms
 *       与 terms，并把其扩展词加入 expandedTerms 与 terms；② 生成相邻两字 bigram，两字都命中 {@link #STOP_CHARS} 的不生成；</li>
 *   <li>纯字母数字 token（长度 ≥2 且含字母）→ 原样加入 terms；</li>
 *   <li>terms 去重并保持顺序：编号 token → 纯字母数字 → 术语词 → 术语扩展词 → bigram，上限 {@value #MAX_TERMS}（超出截断，
 *       bigram 排最后以便被截）；normalized 为处理后的整串，截断 {@value #MAX_NORMALIZED_LENGTH} 字符。</li>
 * </ol>
 */
public final class QueryNormalizer {

    /** 关键词 terms 上限（超出截断，bigram 在最后）。 */
    public static final int MAX_TERMS = 24;
    /** normalized 最大长度。 */
    public static final int MAX_NORMALIZED_LENGTH = 500;

    /**
     * 停用字：包含这些字的 bigram 不生成（避免“要求/什么/怎么/可以/我们”等噪声 bigram），也不生成 unigram。
     */
    public static final Set<Character> STOP_CHARS = toCharSet(
            "的了是吗呢在有个这那些什么怎哪如何多请讲说吗吧啊呀哦嗯你我他她它们把被给让从到于之其该本还也很都就能会可以要求问你");

    /** 归一化结果；各列表均不为 null 且已去重（保持顺序）。 */
    public record NormalizedQuery(
            String normalized,
            List<String> terms,
            List<String> matchedGlossaryTerms,
            List<String> expandedTerms,
            List<String> matchedClauseNos) {

        public NormalizedQuery {
            normalized = normalized == null ? "" : normalized;
            terms = terms == null ? List.of() : List.copyOf(terms);
            matchedGlossaryTerms = matchedGlossaryTerms == null ? List.of() : List.copyOf(matchedGlossaryTerms);
            expandedTerms = expandedTerms == null ? List.of() : List.copyOf(expandedTerms);
            matchedClauseNos = matchedClauseNos == null ? List.of() : List.copyOf(matchedClauseNos);
        }
    }

    private QueryNormalizer() {
    }

    public static NormalizedQuery normalize(String raw, Glossary glossary) {
        if (raw == null) {
            return new NormalizedQuery("", List.of(), List.of(), List.of(), List.of());
        }
        Glossary termsGlossary = glossary == null ? Glossary.empty() : glossary;
        String folded = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder cleaned = new StringBuilder(folded.length());
        for (int i = 0; i < folded.length(); i++) {
            char ch = folded.charAt(i);
            cleaned.append(isAllowed(ch) ? ch : ' ');
        }
        String full = cleaned.toString().replaceAll("\\s+", " ").trim();
        String normalized = full.length() > MAX_NORMALIZED_LENGTH ? full.substring(0, MAX_NORMALIZED_LENGTH) : full;

        LinkedHashSet<String> clauseNoTerms = new LinkedHashSet<>();
        LinkedHashSet<String> plainTerms = new LinkedHashSet<>();
        LinkedHashSet<String> glossaryTerms = new LinkedHashSet<>();
        LinkedHashSet<String> expansionTerms = new LinkedHashSet<>();
        LinkedHashSet<String> bigramTerms = new LinkedHashSet<>();
        LinkedHashSet<String> matchedGlossary = new LinkedHashSet<>();
        LinkedHashSet<String> matchedClauseNos = new LinkedHashSet<>();

        if (!full.isEmpty()) {
            for (String token : full.split(" ")) {
                if (token.isEmpty()) {
                    continue;
                }
                if (isClauseNoLike(token)) {
                    matchedClauseNos.add(token);
                    clauseNoTerms.add(token);
                    continue;
                }
                if (containsCjk(token)) {
                    for (String segment : cjkSegments(token)) {
                        // ① 术语表子串匹配（词与别名都参与；长度 <2 的不参与，避免单字串味）
                        for (String vocab : termsGlossary.vocabulary()) {
                            if (vocab.length() >= 2 && segment.contains(vocab)) {
                                matchedGlossary.add(vocab);
                                glossaryTerms.add(vocab);
                                for (String expansion : termsGlossary.expansionsFor(vocab)) {
                                    if (!expansion.equals(vocab)) {
                                        expansionTerms.add(expansion);
                                    }
                                }
                            }
                        }
                        // ② 相邻两字 bigram（任一字命中停用字则不生成）；不生成 unigram
                        for (int i = 0; i + 1 < segment.length(); i++) {
                            char first = segment.charAt(i);
                            char second = segment.charAt(i + 1);
                            if (!STOP_CHARS.contains(first) && !STOP_CHARS.contains(second)) {
                                bigramTerms.add(new String(new char[]{first, second}));
                            }
                        }
                    }
                    continue;
                }
                if (token.length() >= 2 && containsLetter(token)) {
                    plainTerms.add(token);
                }
            }
        }

        LinkedHashSet<String> all = new LinkedHashSet<>();
        all.addAll(clauseNoTerms);
        all.addAll(plainTerms);
        all.addAll(glossaryTerms);
        all.addAll(expansionTerms);
        all.addAll(bigramTerms);
        List<String> terms;
        if (all.size() > MAX_TERMS) {
            terms = new ArrayList<>(new ArrayList<>(all).subList(0, MAX_TERMS));
        } else {
            terms = new ArrayList<>(all);
        }
        return new NormalizedQuery(normalized, terms, new ArrayList<>(matchedGlossary),
                new ArrayList<>(expansionTerms), new ArrayList<>(matchedClauseNos));
    }

    /** 允许保留的字符：小写字母、数字、CJK、下划线、斜杠、连字符、点；其余（空白、标点、问号等）替换为空格。 */
    static boolean isAllowed(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                || (ch >= '\u4e00' && ch <= '\u9fff')
                || ch == '/' || ch == '_' || ch == '-' || ch == '.';
    }

    /** 条款/标准编号形态：含数字且含 {@code -} 或 {@code /}。 */
    static boolean isClauseNoLike(String token) {
        boolean hasDigit = false;
        boolean hasSep = false;
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            if (ch >= '0' && ch <= '9') {
                hasDigit = true;
            } else if (ch == '-' || ch == '/') {
                hasSep = true;
            }
        }
        return hasDigit && hasSep;
    }

    static boolean containsCjk(String token) {
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            if (ch >= '\u4e00' && ch <= '\u9fff') {
                return true;
            }
        }
        return false;
    }

    static boolean containsLetter(String token) {
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            if (ch >= 'a' && ch <= 'z') {
                return true;
            }
        }
        return false;
    }

    /** 抽取 token 内每个连续 CJK 段（非 CJK 字符作为分隔）。 */
    static List<String> cjkSegments(String token) {
        List<String> segments = new ArrayList<>();
        int start = -1;
        for (int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            boolean cjk = ch >= '\u4e00' && ch <= '\u9fff';
            if (cjk && start < 0) {
                start = i;
            } else if (!cjk && start >= 0) {
                segments.add(token.substring(start, i));
                start = -1;
            }
        }
        if (start >= 0) {
            segments.add(token.substring(start));
        }
        return segments;
    }

    private static Set<Character> toCharSet(String chars) {
        LinkedHashSet<Character> set = new LinkedHashSet<>();
        for (int i = 0; i < chars.length(); i++) {
            set.add(chars.charAt(i));
        }
        return Set.copyOf(set);
    }
}
