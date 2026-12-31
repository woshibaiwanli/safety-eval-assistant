package com.sae.remediation.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;

/**
 * 整改方案 docx 生成器（纯 POI XWPF，无 Spring 依赖，便于独立单测）。
 *
 * <p>结构（m5-spec §B4）：标题「整改方案（演示）」→ 问题摘要表（规范文本/条款/规则等级/扣分/证据状态）→
 * 纠正措施表 → 预防措施表 → 附加措施表（仅 SEVERE 有附加措施时输出）→ 末段标识；
 * 页脚同时写入标识（DRAFT_REFERENCE→“草稿参考，未入台账”、PENDING_EVIDENCE→“证据待补”、
 * 演示库→“演示数据”）。docx 是富文本容器，单元格文本原样写入，不做公式注入转义
 * （与 xlsx 不同，POI 写 docx 不会把文本当公式执行）。</p>
 */
public final class RemediationDocxWriter {

    /** 措施表列头：动作/对象/程度/责任/时限/验证/来源。 */
    private static final String[] MEASURE_HEADERS =
            {"动作", "对象", "程度", "责任", "时限", "验证", "来源"};

    /** docx 输入数据（app 层组装；本类不做业务判定）。 */
    public record DocxData(
            String title,
            List<SummaryRow> summary,
            List<Measure> corrective,
            List<Measure> preventive,
            List<Measure> extraMeasures,
            List<String> flags) {
    }

    /** 问题摘要表一行（两列：标签/值）。 */
    public record SummaryRow(String label, String value) {
    }

    /** 措施一行（结构同 F4Measure；sourceLabel 在展示层转中文）。 */
    public record Measure(
            String action, String object, String degree, String owner,
            String deadline, String verification, String sourceLabel) {
    }

    /** 规则等级中文映射（未知值原样返回）。 */
    public static String severityText(String severity) {
        return switch (severity == null ? "" : severity) {
            case "GENERAL" -> "一般";
            case "IMPORTANT" -> "重要";
            case "SEVERE" -> "严重";
            case "" -> "—";
            default -> severity;
        };
    }

    /** 措施来源中文映射（未知值原样返回）。 */
    public static String sourceLabelText(String sourceLabel) {
        return switch (sourceLabel == null ? "" : sourceLabel) {
            case "BASED_ON_FACT" -> "基于事实";
            case "AI_SUGGESTION" -> "AI 建议";
            case "" -> "—";
            default -> sourceLabel;
        };
    }

    /** 生成 docx 字节流（POI 无法抛受检异常外的错误；IO 失败包装为运行时异常）。 */
    public byte[] write(DocxData data) {
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            // 标题（居中加粗）
            XWPFParagraph title = doc.createParagraph();
            title.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun titleRun = title.createRun();
            titleRun.setText(nz(data.title()));
            titleRun.setBold(true);
            titleRun.setFontSize(18);

            // 一、问题摘要（两列表）
            heading(doc, "一、问题摘要");
            XWPFTable summary = doc.createTable(Math.max(1, data.summary().size()), 2);
            fillTwoColumnTable(summary, data.summary());

            // 二、纠正措施 / 三、预防措施 / 四、附加措施（SEVERE 才有）
            heading(doc, "二、纠正措施");
            fillMeasureTable(doc, data.corrective());
            heading(doc, "三、预防措施");
            fillMeasureTable(doc, data.preventive());
            if (data.extraMeasures() != null && !data.extraMeasures().isEmpty()) {
                heading(doc, "四、附加措施");
                fillMeasureTable(doc, data.extraMeasures());
            }

            // 末段标识
            String flagText = flagsText(data.flags());
            XWPFParagraph flags = doc.createParagraph();
            flags.setSpacingBefore(200);
            XWPFRun flagsRun = flags.createRun();
            flagsRun.setText(flagText);
            flagsRun.setBold(true);

            // 页脚标识（打印可见）
            String footerText = flagText.startsWith("标识：") ? flagText.substring("标识：".length()) : flagText;
            XWPFFooter footer = doc.createFooter(HeaderFooterType.DEFAULT);
            XWPFParagraph footerParagraph = footer.createParagraph();
            footerParagraph.setAlignment(ParagraphAlignment.CENTER);
            footerParagraph.createRun().setText(footerText);

            doc.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("生成整改方案 docx 失败", ex);
        }
    }

    /** 组装标识文案（空标识返回"无"）。 */
    public static String flagsText(List<String> flags) {
        if (flags == null || flags.isEmpty()) {
            return "标识：无";
        }
        return "标识：" + String.join("；", flags);
    }

    private static void heading(XWPFDocument doc, String text) {
        XWPFParagraph paragraph = doc.createParagraph();
        paragraph.setSpacingBefore(120);
        XWPFRun run = paragraph.createRun();
        run.setText(text);
        run.setBold(true);
        run.setFontSize(13);
    }

    private static void fillTwoColumnTable(XWPFTable table, List<SummaryRow> rows) {
        for (int i = 0; i < rows.size(); i++) {
            SummaryRow row = rows.get(i);
            setText(table, i, 0, row.label());
            setText(table, i, 1, row.value());
        }
    }

    private static void fillMeasureTable(XWPFDocument doc, List<Measure> measures) {
        int rows = 1 + (measures == null ? 0 : measures.size());
        XWPFTable table = doc.createTable(rows, MEASURE_HEADERS.length);
        for (int c = 0; c < MEASURE_HEADERS.length; c++) {
            setText(table, 0, c, MEASURE_HEADERS[c]);
            boldRow(table.getRow(0), c);
        }
        for (int r = 0; r < measures.size(); r++) {
            Measure m = measures.get(r);
            setText(table, r + 1, 0, m.action());
            setText(table, r + 1, 1, m.object());
            setText(table, r + 1, 2, m.degree());
            setText(table, r + 1, 3, m.owner());
            setText(table, r + 1, 4, m.deadline());
            setText(table, r + 1, 5, m.verification());
            setText(table, r + 1, 6, sourceLabelText(m.sourceLabel()));
        }
    }

    private static void boldRow(XWPFTableRow row, int cellIndex) {
        row.getCell(cellIndex).getParagraphs().forEach(p ->
                p.getRuns().forEach(r -> r.setBold(true)));
    }

    private static void setText(XWPFTable table, int row, int col, String value) {
        // 单元格文本原样写入，不做转义/清洗（docx 无公式注入风险）
        table.getRow(row).getCell(col).setText(nz(value));
    }

    private static String nz(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }
}
