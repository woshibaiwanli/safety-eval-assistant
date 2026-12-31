package com.sae.ledger.infra;

import com.sae.ledger.domain.CellSanitizer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 台账导出 xlsx 生成器（POI 内存生成，不落盘；契约 §B3）。
 *
 * <p>列：状态/台账ID/问题单ID/项目ID/确认时间/问题类型/严重等级/条款号/规则编码/扣分/扣分状态/证据状态/规范描述。
 * 作废行状态列标注「已作废（不计分）」并置灰色底纹；所有文本单元格经 {@link CellSanitizer}
 * 公式注入防护（危险前缀前置 {@code '}）；扣分写数值单元格。</p>
 */
public final class LedgerXlsxWriter {

    private static final String[] HEADERS = {
            "状态", "台账ID", "问题单ID", "项目ID", "确认时间", "问题类型", "严重等级",
            "条款号", "规则编码", "扣分", "扣分状态", "证据状态", "规范描述"
    };

    private static final String STATUS_CONFIRMED = "已确认";
    private static final String STATUS_VOIDED = "已作废（不计分）";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private LedgerXlsxWriter() {
    }

    /** 生成台账 xlsx 字节。 */
    public static byte[] write(List<LedgerQueryRepository.LedgerRow> rows) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headerStyle = workbook.createCellStyle();
            Font bold = workbook.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);
            headerStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            // 作废行整行灰色底纹：与「已作废（不计分）」状态标注双保险
            CellStyle voidedStyle = workbook.createCellStyle();
            voidedStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            voidedStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            Sheet sheet = workbook.createSheet("复核台账");
            Row header = sheet.createRow(0);
            for (int c = 0; c < HEADERS.length; c++) {
                header.createCell(c).setCellValue(HEADERS[c]);
                header.getCell(c).setCellStyle(headerStyle);
                sheet.setColumnWidth(c, (c == 12) ? 60 * 256 : (c == 4 ? 22 * 256 : 14 * 256));
            }
            sheet.createFreezePane(0, 1);

            int r = 1;
            for (LedgerQueryRepository.LedgerRow row : rows) {
                boolean voided = "VOIDED".equals(row.issueState());
                Row data = sheet.createRow(r++);
                text(data, 0, voided ? STATUS_VOIDED : STATUS_CONFIRMED);
                number(data, 1, BigDecimal.valueOf(row.id()));
                number(data, 2, BigDecimal.valueOf(row.issueId()));
                number(data, 3, BigDecimal.valueOf(row.projectId()));
                text(data, 4, row.confirmedAt() == null ? "" : TIME_FORMAT.format(row.confirmedAt()));
                text(data, 5, row.issueType());
                text(data, 6, row.severity());
                text(data, 7, row.clauseNo());
                text(data, 8, row.ruleCode());
                number(data, 9, row.points());
                text(data, 10, row.pointsState());
                text(data, 11, row.evidenceStatus());
                text(data, 12, row.normalizedText());
                if (voided) {
                    for (int c = 0; c < HEADERS.length; c++) {
                        Cell cell = data.getCell(c);
                        if (cell != null) {
                            cell.setCellStyle(voidedStyle);
                        }
                    }
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("生成台账导出文件失败", ex);
        }
    }

    /** 文本单元格：null 写空串，值经公式注入防护。 */
    private static void text(Row row, int col, String value) {
        row.createCell(col).setCellValue(CellSanitizer.sanitize(value == null ? "" : value));
    }

    /** 数值单元格：null 留空（不写单元格值以外的样式）。 */
    private static void number(Row row, int col, BigDecimal value) {
        if (value == null) {
            row.createCell(col);
            return;
        }
        row.createCell(col).setCellValue(value.doubleValue());
    }
}
