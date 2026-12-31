package com.sae.retrieval.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 检索术语/别名表（纯 Java，无 Spring/IO 依赖）：每行 {@code 词=别名1,别名2}，{@code #} 注释与空行忽略，最多 50 条。
 *
 * <p>只做“别名扩展”（双向），不改写用户原始 query：</p>
 * <ul>
 *   <li>词 → 别名；</li>
 *   <li>别名 → 词 与同词条下的其它别名；</li>
 *   <li>超过 {@value #MAX_ENTRIES} 条的部分忽略（{@link #droppedEntries()} 记录条数，由调用方 warn）；</li>
 *   <li>格式不合法的行记入 {@link #malformedLines()}（1 基行号），由调用方决定是否启动失败。</li>
 * </ul>
 */
public final class Glossary {

    /** 术语表最大词条数（超出忽略）。 */
    public static final int MAX_ENTRIES = 50;

    private static final Glossary EMPTY = new Glossary(Map.of(), 0, List.of(), 0);

    /** 词/别名 → 关联词（不含自身；已冻结）。 */
    private final Map<String, Set<String>> expansions;
    private final int entryCount;
    private final List<Integer> malformedLines;
    private final int droppedEntries;

    private Glossary(Map<String, Set<String>> expansions, int entryCount, List<Integer> malformedLines,
                     int droppedEntries) {
        this.expansions = expansions;
        this.entryCount = entryCount;
        this.malformedLines = malformedLines;
        this.droppedEntries = droppedEntries;
    }

    public static Glossary empty() {
        return EMPTY;
    }

    /**
     * 解析术语表文本行：{@code 词=别名1,别名2}。注释（# 开头）、空行忽略；键为空或没有别名视为格式错误行。
     */
    public static Glossary parse(List<String> lines) {
        Map<String, Set<String>> exp = new LinkedHashMap<>();
        int entries = 0;
        int dropped = 0;
        List<Integer> malformed = new ArrayList<>();
        if (lines != null) {
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i) == null ? "" : lines.get(i);
                if (line.startsWith("\uFEFF")) {
                    line = line.substring(1);
                }
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    malformed.add(i + 1);
                    continue;
                }
                String key = line.substring(0, eq).trim();
                List<String> aliases = new ArrayList<>();
                for (String part : line.substring(eq + 1).split("[,，]")) {
                    String alias = part.trim();
                    if (!alias.isEmpty() && !alias.equals(key) && !aliases.contains(alias)) {
                        aliases.add(alias);
                    }
                }
                if (key.isEmpty() || aliases.isEmpty()) {
                    malformed.add(i + 1);
                    continue;
                }
                if (entries >= MAX_ENTRIES) {
                    dropped++;
                    continue;
                }
                entries++;
                // 词 → 别名
                exp.computeIfAbsent(key, k -> new LinkedHashSet<>()).addAll(aliases);
                // 别名 → 词 与同词条的其它别名
                for (String alias : aliases) {
                    Set<String> targets = exp.computeIfAbsent(alias, k -> new LinkedHashSet<>());
                    targets.add(key);
                    for (String other : aliases) {
                        if (!other.equals(alias)) {
                            targets.add(other);
                        }
                    }
                }
            }
        }
        Map<String, Set<String>> frozen = new LinkedHashMap<>();
        exp.forEach((term, targets) -> frozen.put(term, Collections.unmodifiableSet(new LinkedHashSet<>(targets))));
        return new Glossary(Collections.unmodifiableMap(frozen), entries, List.copyOf(malformed), dropped);
    }

    /** 某词（词或别名）的扩展词；未收录返回空集合。 */
    public Set<String> expansionsFor(String term) {
        if (term == null) {
            return Set.of();
        }
        return expansions.getOrDefault(term, Set.of());
    }

    /** 术语表词条数（{@code 词=别名…} 的有效行数，不含注释/空行；超出 50 条的不计）。 */
    public int entryCount() {
        return entryCount;
    }

    /** 同 {@link #entryCount()}。 */
    public int size() {
        return entryCount;
    }

    /** 全部词与别名（按首次出现顺序；用于子串匹配与统计）。 */
    public Set<String> vocabulary() {
        return expansions.keySet();
    }

    /** 全部“词/别名 → 关联词”映射（只读）。 */
    public Map<String, Set<String>> expansions() {
        return expansions;
    }

    /** 格式错误行的 1 基行号（空表示全部合法）。 */
    public List<Integer> malformedLines() {
        return malformedLines;
    }

    /** 超过 {@value #MAX_ENTRIES} 条被忽略的词条数。 */
    public int droppedEntries() {
        return droppedEntries;
    }
}
