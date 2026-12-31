package com.sae.retrieval.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * QueryNormalizer 纯单测（不依赖 Spring）：全角/空白归一、条款号 token、术语扩展、停用字 bigram 过滤、terms 上限。
 */
class QueryNormalizerTest {

    private static final Glossary GLOSSARY = Glossary.parse(List.of(
            "灭火器=灭火器材,消防器材",
            "应急演练=应急演习,演练",
            "高处作业=登高作业"));

    @Test
    void normalizesFullWidthCaseWhitespaceAndPunctuation() {
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize("  ＳＹＮ－ＬＸＦＤ－０４－００１　这条讲的是什么要求？ ", GLOSSARY);
        assertThat(nq.normalized()).isEqualTo("syn-lxfd-04-001 这条讲的是什么要求");
        assertThat(nq.matchedClauseNos()).containsExactly("syn-lxfd-04-001");
        // 编号 token 整体进 terms，不拆 bigram；中文段全是停用字/停用字组合 → 不产生 bigram
        assertThat(nq.terms()).containsExactly("syn-lxfd-04-001");
        assertThat(nq.matchedGlossaryTerms()).isEmpty();
        assertThat(nq.expandedTerms()).isEmpty();
    }

    @Test
    void recognizesStandardNumberTokensWithSlashOrHyphen() {
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize("GB/T-50444-2008 和 syn-lxfd-04-001 有什么区别", GLOSSARY);
        assertThat(nq.matchedClauseNos()).containsExactly("gb/t-50444-2008", "syn-lxfd-04-001");
        assertThat(nq.terms()).contains("gb/t-50444-2008", "syn-lxfd-04-001");
        // 编号 token 排在 terms 最前
        assertThat(nq.terms().subList(0, 2)).containsExactly("gb/t-50444-2008", "syn-lxfd-04-001");
        // 普通数字（不含 - 或 /）不当作编号
        QueryNormalizer.NormalizedQuery plain = QueryNormalizer.normalize("2026 年评估", GLOSSARY);
        assertThat(plain.matchedClauseNos()).isEmpty();
        assertThat(plain.terms()).doesNotContain("2026");
    }

    @Test
    void expandsGlossaryTermsAndAliases() {
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize("应急演练多久组织一次", GLOSSARY);
        // “应急演练”段同时包含词“应急演练”与别名“演练”（子串匹配）
        assertThat(nq.matchedGlossaryTerms()).containsExactly("应急演练", "演练");
        assertThat(nq.expandedTerms()).containsExactly("应急演习", "演练", "应急演练");
        assertThat(nq.terms()).startsWith("应急演练", "演练", "应急演习");
        assertThat(nq.terms()).contains("应急", "急演");

        QueryNormalizer.NormalizedQuery alias = QueryNormalizer.normalize("灭火器材放在哪", GLOSSARY);
        assertThat(alias.matchedGlossaryTerms()).contains("灭火器", "灭火器材");
        assertThat(alias.expandedTerms()).contains("消防器材");
        assertThat(alias.terms()).contains("灭火器", "灭火器材", "消防器材");
    }

    @Test
    void filtersStopCharsInBigramsAndNeverEmitsUnigrams() {
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize("灭火器的检查要求是什么", GLOSSARY);
        // 灭火、火器、检查 保留；器的/的检/查要/要求/什么 等含停用字的 bigram 被过滤
        assertThat(nq.terms()).contains("灭火器", "灭火", "火器", "检查");
        assertThat(nq.terms()).doesNotContain("要求", "什么", "器的", "的检", "查要", "灭火器检");
        // 不生成 unigram（单个汉字不作为 term；术语词/别名除外）
        assertThat(nq.terms()).doesNotContain("灭", "火", "检", "查", "器");

        QueryNormalizer.NormalizedQuery allStop = QueryNormalizer.normalize("我们的要求是什么", GLOSSARY);
        assertThat(allStop.terms()).isEmpty();
    }

    @Test
    void keepsPlainAlphanumericTokensAndDropsSingleCharsAndPureDigits() {
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize("fire extinguisher 2026 a 灭火", GLOSSARY);
        assertThat(nq.terms()).contains("fire", "extinguisher");
        assertThat(nq.terms()).doesNotContain("2026", "a");
    }

    @Test
    void truncatesTermsTo24KeepingNumberAndGlossaryTermsFirst() {
        // 不含停用字、无术语命中的长中文串 → 产生 30+ 个不同 bigram
        String raw = "风电机组塔筒叶片齿轮箱变桨偏航液压制动冷却润滑紧固螺栓帽盖板轴封圈垫环带轮槽";
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize(raw, GLOSSARY);
        assertThat(nq.terms()).hasSize(QueryNormalizer.MAX_TERMS);
        // 前几个是顺序 bigram（风电机组 → 风电、电机、机组...）
        assertThat(nq.terms().subList(0, 3)).containsExactly("风电", "电机", "机组");

        // 编号 token 与术语词优先保留，不会被 bigram 挤掉
        QueryNormalizer.NormalizedQuery mixed = QueryNormalizer.normalize("SYN-LXFD-04-001 灭火器 " + raw, GLOSSARY);
        assertThat(mixed.terms()).hasSize(24);
        assertThat(mixed.terms().get(0)).isEqualTo("syn-lxfd-04-001");
        assertThat(mixed.terms()).contains("灭火器", "灭火器材", "消防器材");
    }

    @Test
    void truncatesNormalizedStringTo500Chars() {
        String raw = "灭火器".repeat(400);
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize(raw, GLOSSARY);
        assertThat(nq.normalized()).hasSize(QueryNormalizer.MAX_NORMALIZED_LENGTH);
    }

    @Test
    void handlesNullAndEmptyInput() {
        QueryNormalizer.NormalizedQuery nullResult = QueryNormalizer.normalize(null, GLOSSARY);
        assertThat(nullResult.normalized()).isEmpty();
        assertThat(nullResult.terms()).isEmpty();
        assertThat(nullResult.matchedGlossaryTerms()).isEmpty();
        assertThat(nullResult.expandedTerms()).isEmpty();
        assertThat(nullResult.matchedClauseNos()).isEmpty();

        QueryNormalizer.NormalizedQuery empty = QueryNormalizer.normalize("  ？？！  ", null);
        assertThat(empty.normalized()).isEmpty();
        assertThat(empty.terms()).isEmpty();
    }

    @Test
    void glossaryParsesCommentsAliasesBidirectionalExpansionAndLimits() {
        Glossary glossary = Glossary.parse(new ArrayList<>(List.of(
                "# 注释",
                "",
                " 灭火器 = 灭火器材 , 消防器材 ",
                "应急演练=应急演习,演练",
                "坏行没有等号",
                "空别名=")));
        assertThat(glossary.entryCount()).isEqualTo(2);
        assertThat(glossary.malformedLines()).containsExactly(5, 6);
        assertThat(glossary.expansionsFor("灭火器")).containsExactly("灭火器材", "消防器材");
        assertThat(glossary.expansionsFor("灭火器材")).containsExactly("灭火器", "消防器材");
        assertThat(glossary.expansionsFor("消防器材")).containsExactly("灭火器", "灭火器材");
        assertThat(glossary.expansionsFor("不存在")).isEmpty();
        assertThat(glossary.expansionsFor(null)).isEmpty();

        // 最多 50 条，超出忽略并计数
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 55; i++) {
            many.add("词" + i + "=别名" + i);
        }
        Glossary limited = Glossary.parse(many);
        assertThat(limited.entryCount()).isEqualTo(Glossary.MAX_ENTRIES);
        assertThat(limited.droppedEntries()).isEqualTo(5);
        assertThat(limited.expansionsFor("词49")).containsExactly("别名49");
        assertThat(limited.expansionsFor("词50")).isEmpty();
    }

    @Test
    void defaultGlossaryResourceHasTwelveEntries() throws Exception {
        try (var in = getClass().getClassLoader().getResourceAsStream("retrieval/glossary.txt")) {
            assertThat(in).isNotNull();
            List<String> lines = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines().toList();
            Glossary glossary = Glossary.parse(lines);
            assertThat(glossary.malformedLines()).isEmpty();
            assertThat(glossary.droppedEntries()).isZero();
            assertThat(glossary.entryCount()).isEqualTo(12);
            assertThat(glossary.expansionsFor("灭火器")).contains("灭火器材", "消防器材");
            assertThat(glossary.expansionsFor("作业票")).contains("作业许可", "工作票");
        }
    }
}
