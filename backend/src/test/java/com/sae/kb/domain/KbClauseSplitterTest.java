package com.sae.kb.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** ClauseSplitter 纯单测：第X条 / 多级编号两种模式、跨页锚点、排除规则、强制属性启发式、上限截断。 */
class KbClauseSplitterTest {

    private static ParsedDocument doc(String... pageTexts) {
        StringBuilder full = new StringBuilder();
        java.util.List<ParsedPage> pages = new java.util.ArrayList<>();
        for (int i = 0; i < pageTexts.length; i++) {
            pages.add(new ParsedPage(i + 1, pageTexts[i], full.length()));
            full.append(pageTexts[i]);
        }
        return new ParsedDocument(pageTexts.length, full.toString(), pages);
    }

    @Test
    void splitsArticlePatternWithTitleAndMandatoryHeuristic() {
        String text = "第一条 总则\n为了加强安全管理，生产经营单位应当建立安全管理制度。\n"
                + "第二条 术语\n本标准所用术语定义如下，宜参照执行。\n"
                + "第三条 其他事项\n本条不含关键词。\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), "12");

        assertThat(clauses).hasSize(3);
        assertThat(clauses.get(0).clauseNo()).isEqualTo("第一条");
        assertThat(clauses.get(0).title()).isEqualTo("总则");
        assertThat(clauses.get(0).textContent()).isEqualTo("第一条 总则\n为了加强安全管理，生产经营单位应当建立安全管理制度。");
        assertThat(clauses.get(0).sortNo()).isEqualTo(1);
        assertThat(clauses.get(0).mandatory()).isEqualTo(Mandatory.MANDATORY);
        assertThat(clauses.get(0).startOffsetInDoc()).isZero();
        assertThat(clauses.get(0).endOffsetInDoc()).isEqualTo(clauses.get(0).textContent().length());

        assertThat(clauses.get(1).clauseNo()).isEqualTo("第二条");
        assertThat(clauses.get(1).title()).isEqualTo("术语");
        assertThat(clauses.get(1).mandatory()).isEqualTo(Mandatory.RECOMMENDED);
        assertThat(clauses.get(1).sortNo()).isEqualTo(2);

        assertThat(clauses.get(2).clauseNo()).isEqualTo("第三条");
        assertThat(clauses.get(2).mandatory()).isEqualTo(Mandatory.UNSPECIFIED);

        // 锚点：单页一个 anchor，偏移精确指向页文本
        Anchor anchor = clauses.get(0).anchors().get(0);
        assertThat(anchor.page()).isEqualTo(1);
        assertThat(anchor.charStart()).isZero();
        assertThat(anchor.charEnd()).isEqualTo(clauses.get(0).textContent().length());
        assertThat(anchor.clauseNoPath()).isEqualTo("第一条");
        assertThat(anchor.fileId()).isEqualTo("12");
        assertThat(text.substring(anchor.charStart(), anchor.charEnd())).isEqualTo(clauses.get(0).textContent());
    }

    @Test
    void splitsNumberedPatternWithLevelAndPath() {
        String text = "4.1 Fire extinguisher\nExtinguishers must be inspected monthly.\n"
                + "4.1.1 Inspection records\nRecords shall be kept for one year.\n"
                + "4.2 Emergency plan\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), "7");

        assertThat(clauses).hasSize(3);
        assertThat(clauses.get(0).clauseNo()).isEqualTo("4.1");
        assertThat(clauses.get(0).title()).isEqualTo("Fire extinguisher");
        assertThat(clauses.get(0).textContent())
                .isEqualTo("4.1 Fire extinguisher\nExtinguishers must be inspected monthly.");
        assertThat(ClauseNumbering.levelOf("4.1")).isEqualTo(2);
        assertThat(ClauseNumbering.pathOf("4.1")).isEqualTo("4/4.1");
        assertThat(clauses.get(1).clauseNo()).isEqualTo("4.1.1");
        assertThat(ClauseNumbering.levelOf("4.1.1")).isEqualTo(3);
        assertThat(ClauseNumbering.pathOf("4.1.1")).isEqualTo("4/4.1/4.1.1");
        assertThat(ClauseNumbering.levelOf("第四条")).isEqualTo(1);
        assertThat(ClauseNumbering.pathOf("第四条")).isEqualTo("第四条");
        assertThat(clauses.get(2).clauseNo()).isEqualTo("4.2");
        assertThat(clauses.get(2).title()).isEqualTo("Emergency plan");
        assertThat(clauses.get(2).textContent()).isEqualTo("4.2 Emergency plan");
        assertThat(clauses).extracting(ParsedClause::sortNo).containsExactly(1, 2, 3);
    }

    @Test
    void numberedLineWithoutTitleIsAlsoAClause() {
        String text = "5.1\n内容一。\n5.2 标题二\n内容二。\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), null);
        assertThat(clauses).hasSize(2);
        assertThat(clauses.get(0).clauseNo()).isEqualTo("5.1");
        assertThat(clauses.get(0).title()).isEmpty();
        assertThat(clauses.get(0).textContent()).isEqualTo("5.1\n内容一。");
    }

    @Test
    void clauseSpanningPagesGetsOneAnchorPerPage() {
        String page1 = "1.1 总则\n第一页正文内容，应当严格执行。\n";
        String page2 = "续页内容继续。\n1.2 范围\n第二页正文。\n";
        ParsedDocument doc = doc(page1, page2);
        List<ParsedClause> clauses = ClauseSplitter.split(doc, "99");

        assertThat(clauses).hasSize(2);
        ParsedClause first = clauses.get(0);
        assertThat(first.textContent()).isEqualTo("1.1 总则\n第一页正文内容，应当严格执行。\n续页内容继续。");
        assertThat(first.anchors()).hasSize(2);
        Anchor a1 = first.anchors().get(0);
        Anchor a2 = first.anchors().get(1);
        assertThat(a1.page()).isEqualTo(1);
        assertThat(a1.charStart()).isZero();
        assertThat(a1.charEnd()).isEqualTo(page1.length());
        assertThat(page1.substring(a1.charStart(), a1.charEnd())).contains("1.1 总则");
        assertThat(a2.page()).isEqualTo(2);
        assertThat(a2.charStart()).isZero();
        assertThat(a2.charEnd()).isEqualTo(page2.indexOf("续页内容继续。") + "续页内容继续。".length());
        assertThat(page2.substring(a2.charStart(), a2.charEnd())).isEqualTo("续页内容继续。");
        assertThat(a2.clauseNoPath()).isEqualTo("1.1");
        assertThat(a2.fileId()).isEqualTo("99");

        ParsedClause second = clauses.get(1);
        assertThat(second.clauseNo()).isEqualTo("1.2");
        assertThat(second.anchors()).hasSize(1);
        assertThat(second.anchors().get(0).page()).isEqualTo(2);
        assertThat(second.anchors().get(0).charStart()).isEqualTo(page2.indexOf("1.2 范围"));
    }

    @Test
    void returnsEmptyWhenNoClausePattern() {
        assertThat(ClauseSplitter.split(doc("这是一段没有条款结构的普通文字。\n仅供参考，不构成条款。\n"), "1")).isEmpty();
        assertThat(ClauseSplitter.split(doc("   \n\n  "), "1")).isEmpty();
        assertThat(ClauseSplitter.split(new ParsedDocument(0, "", List.of()), "1")).isEmpty();
    }

    @Test
    void excludesLinesThatLookLikeNumbersButAreNotClauses() {
        String text = "表4.1 设备清单\n"
                + "图4.1 系统示意\n"
                + "注：本表为说明。\n"
                + "附录A 参考资料\n"
                + "参考文献 1.1 标准\n"
                + "4.1% 的事故发生在夜间。\n"
                + "4.1 号机组应定期检查。\n"
                + "4.1 m/s 以下风速停止作业。\n"
                + "4.1 kW 电机功率。\n"
                + "4.1 年的数据统计。\n"
                + "2024.01 年度计划。\n"
                + "4.10 不应识别为条款。\n"
                + "4.1 有效条款\n本条是唯一被识别的条款。\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), "1");

        assertThat(clauses).hasSize(1);
        assertThat(clauses.get(0).clauseNo()).isEqualTo("4.1");
        assertThat(clauses.get(0).title()).isEqualTo("有效条款");
        assertThat(clauses.get(0).textContent()).isEqualTo("4.1 有效条款\n本条是唯一被识别的条款。");
        assertThat(clauses.get(0).startOffsetInDoc()).isEqualTo(text.indexOf("4.1 有效条款"));
    }

    @Test
    void articlePatternAllowsChineseNumbersAndDigits() {
        String text = "第十二条 消防设施\n应当配置灭火器。\n第3条 附则\n自发布之日起施行。\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), "1");
        assertThat(clauses).hasSize(2);
        assertThat(clauses.get(0).clauseNo()).isEqualTo("第十二条");
        assertThat(clauses.get(0).title()).isEqualTo("消防设施");
        assertThat(clauses.get(1).clauseNo()).isEqualTo("第3条");
        assertThat(clauses.get(1).title()).isEqualTo("附则");
        assertThat(clauses.get(1).textContent()).isEqualTo("第3条 附则\n自发布之日起施行。");
    }

    @Test
    void leadingWhitespaceIsToleratedAndTrailingWhitespaceTrimmed() {
        String text = "  5.1 作业安全  \n  必须佩戴安全帽。  \n\n\n5.2 其他\n内容。\n\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), "1");
        assertThat(clauses).hasSize(2);
        assertThat(clauses.get(0).clauseNo()).isEqualTo("5.1");
        assertThat(clauses.get(0).title()).isEqualTo("作业安全");
        assertThat(clauses.get(0).textContent()).endsWith("必须佩戴安全帽。");
        assertThat(clauses.get(0).textContent()).doesNotEndWith("\n");
        assertThat(clauses.get(1).textContent()).isEqualTo("5.2 其他\n内容。");
    }

    @Test
    void mandatoryInferenceCoversKeywords() {
        assertThat(ClauseSplitter.inferMandatory("严禁违章指挥")).isEqualTo(Mandatory.MANDATORY);
        assertThat(ClauseSplitter.inferMandatory("不得擅自拆除")).isEqualTo(Mandatory.MANDATORY);
        assertThat(ClauseSplitter.inferMandatory("必须按规定执行")).isEqualTo(Mandatory.MANDATORY);
        assertThat(ClauseSplitter.inferMandatory("应当定期检查")).isEqualTo(Mandatory.MANDATORY);
        assertThat(ClauseSplitter.inferMandatory("应设置警示标识")).isEqualTo(Mandatory.MANDATORY);
        assertThat(ClauseSplitter.inferMandatory("宜设置围栏")).isEqualTo(Mandatory.RECOMMENDED);
        assertThat(ClauseSplitter.inferMandatory("可自愿参加")).isEqualTo(Mandatory.RECOMMENDED);
        assertThat(ClauseSplitter.inferMandatory("其他未列明事项")).isEqualTo(Mandatory.UNSPECIFIED);
        assertThat(ClauseSplitter.inferMandatory(null)).isEqualTo(Mandatory.UNSPECIFIED);
    }

    @Test
    void truncatesOverlongTitleAndTextButKeepsAnchor() {
        String longTitle = "标".repeat(260);
        String longBody = "字".repeat(25000);
        String text = "1.1 " + longTitle + "\n" + longBody + "\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), "5");

        assertThat(clauses).hasSize(1);
        ParsedClause clause = clauses.get(0);
        assertThat(clause.title()).hasSize(200);
        assertThat(clause.textContent()).hasSize(20000);
        assertThat(clause.endOffsetInDoc() - clause.startOffsetInDoc()).isEqualTo(20000);
        assertThat(clause.anchors()).isNotEmpty();
        assertThat(clause.anchors().get(0).charEnd()).isGreaterThan(clause.anchors().get(0).charStart());
    }

    @Test
    void detectsClauseAfterIntroParagraph() {
        String text = "前 言\n本标准依据有关要求制定。\n\n4.1 范围\n本标准规定了评估要求。\n4.2 规范性引用文件\n下列文件中的条款适用。\n";
        List<ParsedClause> clauses = ClauseSplitter.split(doc(text), "3");
        assertThat(clauses).hasSize(2);
        assertThat(clauses).extracting(ParsedClause::clauseNo).containsExactly("4.1", "4.2");
        assertThat(clauses.get(0).startOffsetInDoc()).isEqualTo(text.indexOf("4.1 范围"));
    }
}
