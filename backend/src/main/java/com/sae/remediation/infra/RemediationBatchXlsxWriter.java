package com.sae.remediation.infra;

import com.sae.remediation.domain.CellSanitizer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 批量整改 xlsx 生成器（POI 内存生成，不落盘；M6 F4-2）：
 *
 * <ul>
 *   <li>{@link #template()}：下载模板（列：问题单ID | 补充说明 | 覆盖责任部门 | 覆盖时限 + 填写说明工作表）；</li>
 *   <li>{@link #errorReport(List)}：错误报告（行号/列名/原因/原始内容）；</li>
 *   <li>{@link #resultExport(List)}：结果导出（行号/问题单ID/状态/整改方案ID/版本/错误原因）。</li>
 * </ul>
 *
 * <p>所有文本单元格经 {@link CellSanitizer} 公式注入防护（remediation.domain 自带，裁决见该类注释）。</p>
 */
public final class RemediationBatchXlsxWriter {

    /** 模板表头（顺序与 BatchFileParser 的列匹配保持一致；测试与前端联调用）。 */
    public static final String[] TEMPLATE_HEADERS = {"问题单ID", "补充说明", "覆盖责任部门", "覆盖时限"};

    private static final String[] ERROR_HEADERS = {"行号", "列名", "原因", "原始内容"};
    private static final String[] RESULT_HEADERS = {"行号", "问题单ID", "状态", "整改方案ID", "版本", "错误原因"};

    /** 错误报告行。 */
    public record ErrorReportRow(int rowNo, String column, String reason, String rawContent) {
    }

    /** 结果导出行。 */
    public record ResultRow(int rowNo, String issueId, String statusText, String remediationId, String version,
                            String errorMessage) {
    }

    private RemediationBatchXlsxWriter() {
    }

    /** 生成批量整改模板 xlsx 字节（无示例数据行，避免示例问题单ID被误导入）。 */
    public static byte[] template() {
        return build("批量整改导入", TEMPLATE_HEADERS, sheet -> { }, true);
    }

    /** 生成错误报告 xlsx 字节（列名/行号为系统生成值直接写入；原因/原始内容做公式注入防护）。 */
    public static byte[] errorReport(List<ErrorReportRow> rows) {
        return build("错误报告", ERROR_HEADERS, sheet -> {
            int r = 1;
            for (ErrorReportRow row : rows) {
                Row data = sheet.createRow(r++);
                data.createCell(0).setCellValue(String.valueOf(row.rowNo()));
                data.createCell(1).setCellValue(row.column() == null ? "" : row.column());
                text(data, 2, row.reason());
                text(data, 3, row.rawContent());
            }
        }, false);
    }

    /** 生成结果导出 xlsx 字节。 */
    public static byte[] resultExport(List<ResultRow> rows) {
        return build("结果导出", RESULT_HEADERS, sheet -> {
            int r = 1;
            for (ResultRow row : rows) {
                Row data = sheet.createRow(r++);
                text(data, 0, String.valueOf(row.rowNo()));
                text(data, 1, row.issueId());
                text(data, 2, row.statusText());
                text(data, 3, row.remediationId());
                text(data, 4, row.version());
                text(data, 5, row.errorMessage());
            }
        }, false);
    }

    // ------------------------------------------------------------------ 内部

    private static byte[] build(String sheetName, String[] headers, Consumer<Sheet> dataWriter,
                                boolean withGuideSheet) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headerStyle = headerStyle(workbook);
            Sheet sheet = workbook.createSheet(sheetName);
            Row header = sheet.createRow(0);
            for (int c = 0; c < headers.length; c++) {
                header.createCell(c).setCellValue(headers[c]);
                header.getCell(c).setCellStyle(headerStyle);
                sheet.setColumnWidth(c, (c >= 2) ? 40 * 256 : 16 * 256);
            }
            sheet.createFreezePane(0, 1);
            dataWriter.accept(sheet);
            if (withGuideSheet) {
                writeGuideSheet(workbook, headerStyle);
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("生成批量整改 xlsx 失败", ex);
        }
    }

    private static void writeGuideSheet(XSSFWorkbook workbook, CellStyle headerStyle) {
        Sheet guide = workbook.createSheet("填写说明");
        String[][] guideRows = {
                {"问题单ID", "必填", "问题单 id 数字；批量仅处理提交者名下已确认（CONFIRMED）问题单；最多 200 行"},
                {"补充说明", "可选", "拼进整改生成的上下文，不超过 200 字"},
                {"覆盖责任部门", "可选", "覆盖生成的所有措施的责任部门文案（不编造姓名）"},
                {"覆盖时限", "可选", "覆盖生成的所有措施的整改时限（如：3 个工作日）"},
                {"填写须知", "", "第 1 行必须是表头且列名不可修改；整行空白自动跳过；存在错误行时整批不提交，可下载错误报告定位"}
        };
        Row header = guide.createRow(0);
        header.createCell(0).setCellValue("列名");
        header.createCell(1).setCellValue("是否必填");
        header.createCell(2).setCellValue("说明");
        for (int c = 0; c < 3; c++) {
            header.getCell(c).setCellStyle(headerStyle);
        }
        guide.setColumnWidth(0, 16 * 256);
        guide.setColumnWidth(1, 10 * 256);
        guide.setColumnWidth(2, 90 * 256);
        for (int r = 0; r < guideRows.length; r++) {
            Row row = guide.createRow(r + 1);
            for (int c = 0; c < guideRows[r].length; c++) {
                row.createCell(c).setCellValue(guideRows[r][c]);
            }
        }
    }

    private static CellStyle headerStyle(XSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font bold = workbook.createFont();
        bold.setBold(true);
        style.setFont(bold);
        style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }

    /** 写文本单元格（公式注入防护）。 */
    private static void text(Row row, int col, String value) {
        row.createCell(col).setCellValue(CellSanitizer.sanitize(value == null ? "" : value));
    }
}
