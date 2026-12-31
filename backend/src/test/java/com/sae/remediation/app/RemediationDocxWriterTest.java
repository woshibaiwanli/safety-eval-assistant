package com.sae.remediation.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.remediation.app.RemediationDocxWriter.DocxData;
import com.sae.remediation.app.RemediationDocxWriter.Measure;
import com.sae.remediation.app.RemediationDocxWriter.SummaryRow;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

/**
 * 整改方案 docx 生成器单测：表格结构与行数、标识文案（末段 + 页脚）、
 * 特殊字符（如 = 开头的公式样式文本）原样输出——docx 是富文本容器，不需要转义。
 */
class RemediationDocxWriterTest {

    private final RemediationDocxWriter writer = new RemediationDocxWriter();

    private static Measure measure(String action, String source) {
        return new Measure(action, "灭火器", "立即", "【待确认责任部门】", "立即（24 小时内）",
                "复查现场并留存整改后记录/照片", source);
    }

    private static DocxData data(List<Measure> extra) {
        return new DocxData(
                "整改方案（演示）",
                List.of(new SummaryRow("规范文本", "2026-12-31 检查发现，风机机舱灭火器压力表超压。"),
                        new SummaryRow("条款", "SYN-LXFD-04-001 风机机舱灭火器配置与检查"),
                        new SummaryRow("规则等级", RemediationDocxWriter.severityText("SEVERE")),
                        new SummaryRow("扣分", "2"),
                        new SummaryRow("证据状态", "证据待补")),
                List.of(measure("对风机机舱的灭火器立即泄压并复检", "BASED_ON_FACT"),
                        measure("补齐灭火器检查记录并注明本次缺陷", "BASED_ON_FACT")),
                List.of(measure("按 SYN-LXFD-04-001 要求建立周期检查机制", "BASED_ON_FACT"),
                        measure("负责人复核 + 月度抽查", "AI_SUGGESTION"),
                        measure("开展灭火器使用培训交底", "AI_SUGGESTION")),
                extra,
                List.of("草稿参考，未入台账", "证据待补", "演示数据"));
    }

    @Test
    void writesTitleSummaryAndMeasureTablesWithFlags() throws IOException {
        byte[] bytes = writer.write(data(List.of(measure("专项排查同类设施", "AI_SUGGESTION"),
                measure("考核问责建议", "AI_SUGGESTION"))));

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            String text = allText(doc);
            // 标题与章节
            assertThat(text).contains("整改方案（演示）");
            assertThat(text).contains("一、问题摘要");
            assertThat(text).contains("二、纠正措施");
            assertThat(text).contains("三、预防措施");
            assertThat(text).contains("四、附加措施");
            // 表格：摘要 + 纠正 + 预防 + 附加 = 4 张
            assertThat(doc.getTables()).hasSize(4);
            // 摘要表 5 行；措施表 = 表头 1 行 + 2 行
            XWPFTable summary = doc.getTables().get(0);
            assertThat(summary.getRows()).hasSize(5);
            assertThat(cellText(summary, 0, 0)).isEqualTo("规范文本");
            assertThat(cellText(summary, 4, 1)).isEqualTo("证据待补");
            XWPFTable corrective = doc.getTables().get(1);
            assertThat(corrective.getRows()).hasSize(3);
            assertThat(cellText(corrective, 0, 6)).isEqualTo("来源");
            assertThat(cellText(corrective, 1, 6)).isEqualTo("基于事实");
            // 预防表 4 行（表头 + 3）；来源列中文映射
            XWPFTable preventive = doc.getTables().get(2);
            assertThat(preventive.getRows()).hasSize(4);
            assertThat(cellText(preventive, 2, 6)).isEqualTo("AI 建议");
            // 规则等级中文映射
            assertThat(cellText(summary, 2, 1)).isEqualTo("严重");
            // 标识文案：末段 + 页脚
            assertThat(text).contains("标识：草稿参考，未入台账；证据待补；演示数据");
            assertThat(footerText(doc)).contains("草稿参考，未入台账");
            assertThat(footerText(doc)).contains("证据待补");
            assertThat(footerText(doc)).contains("演示数据");
        }
    }

    @Test
    void omitsExtraSectionWhenNoExtraMeasures() throws IOException {
        byte[] bytes = writer.write(data(List.of()));
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            assertThat(doc.getTables()).hasSize(3); // 无附加措施 → 不生成第四张表
            assertThat(allText(doc)).doesNotContain("四、附加措施");
        }
    }

    @Test
    void writesFormulaLikeTextVerbatimWithoutEscaping() throws IOException {
        // docx 单元格文本原样写入：= + - @ \t 等开头字符不转义、不丢失
        Measure tricky = new Measure("=1+1@SUM(A1)\tcmd", "+对象", "-程度", "@owner", "\t时限", "=验证",
                "BASED_ON_FACT");
        DocxData docxData = new DocxData("整改方案（演示）",
                List.of(new SummaryRow("规范文本", "=风险公式")),
                List.of(tricky), List.of(), List.of(), List.of("证据待补"));
        byte[] bytes = writer.write(docxData);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            XWPFTable corrective = doc.getTables().get(1);
            assertThat(cellText(corrective, 1, 0)).isEqualTo("=1+1@SUM(A1)\tcmd");
            assertThat(cellText(corrective, 1, 1)).isEqualTo("+对象");
            assertThat(cellText(corrective, 1, 2)).isEqualTo("-程度");
            assertThat(cellText(corrective, 1, 3)).isEqualTo("@owner");
            assertThat(cellText(corrective, 1, 4)).isEqualTo("\t时限");
            assertThat(cellText(corrective, 1, 5)).isEqualTo("=验证");
            assertThat(cellText(doc.getTables().get(0), 0, 1)).isEqualTo("=风险公式");
        }
    }

    private static String cellText(XWPFTable table, int row, int col) {
        return table.getRow(row).getCell(col).getText();
    }

    private static String allText(XWPFDocument doc) {
        StringBuilder sb = new StringBuilder();
        doc.getParagraphs().forEach(p -> sb.append(p.getText()).append('\n'));
        doc.getTables().forEach(t -> t.getRows().forEach(r ->
                r.getTableCells().forEach(c -> sb.append(c.getText()).append('\n'))));
        return sb.toString();
    }

    private static String footerText(XWPFDocument doc) {
        StringBuilder sb = new StringBuilder();
        doc.getFooterList().forEach(f -> f.getParagraphs().forEach(p -> sb.append(p.getText())));
        return sb.toString();
    }
}
