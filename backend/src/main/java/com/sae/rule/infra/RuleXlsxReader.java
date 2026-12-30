package com.sae.rule.infra;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.rule.domain.RawCell;
import com.sae.rule.domain.RuleImportRowParser;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 规则导入 xlsx 读取器（POI）：只读第一个工作表；第 1 行为表头，其余为非空数据行。
 *
 * <p>单元格类型转换：STRING→文本；NUMERIC 且日期格式→LocalDate，否则→BigDecimal；BOOLEAN→"true"/"false"；
 * 公式取缓存结果；其余按空单元格。整行全空的行跳过（行号仍为 Excel 1 基行号）。
 * 文件损坏/非 xlsx/无工作表/缺表头/数据行超过 {@link RuleImportRowParser#MAX_DATA_ROWS} 行 → 400 SAE-RULE-1002。</p>
 */
public final class RuleXlsxReader {

    /** 一行原始数据：rowNo 为 Excel 1 基行号，cells 与表头列下标对齐。 */
    public record RawRow(int rowNo, List<RawCell> cells) {
    }

    /** 读出的工作表：表头文本（已去空白）与非空数据行。 */
    public record RawSheet(List<String> headers, List<RawRow> rows) {
    }

    private RuleXlsxReader() {
    }

    public static RawSheet read(byte[] bytes) {
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new ApiException(ErrorCode.RULE_1002, "工作簿中没有工作表");
            }
            Sheet sheet = workbook.getSheetAt(0);
            Row headerRow = sheet.getRow(0);
            if (headerRow == null || headerRow.getLastCellNum() <= 0) {
                throw new ApiException(ErrorCode.RULE_1002, "缺少表头行（第 1 行）");
            }
            DataFormatter formatter = new DataFormatter();
            int width = headerRow.getLastCellNum();
            List<String> headers = new ArrayList<>(width);
            for (int c = 0; c < width; c++) {
                Cell cell = headerRow.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                headers.add(cell == null ? "" : formatter.formatCellValue(cell).trim());
            }

            List<RawRow> rows = new ArrayList<>();
            int lastRow = sheet.getLastRowNum();
            for (int r = 1; r <= lastRow; r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                List<RawCell> cells = new ArrayList<>(width);
                boolean any = false;
                for (int c = 0; c < width; c++) {
                    RawCell rawCell = toRawCell(row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL));
                    if (!rawCell.isBlank()) {
                        any = true;
                    }
                    cells.add(rawCell);
                }
                if (!any) {
                    continue;
                }
                if (rows.size() >= RuleImportRowParser.MAX_DATA_ROWS) {
                    throw new ApiException(ErrorCode.RULE_1002,
                            "导入文件数据行超过上限 " + RuleImportRowParser.MAX_DATA_ROWS + " 行");
                }
                rows.add(new RawRow(r + 1, List.copyOf(cells)));
            }
            return new RawSheet(List.copyOf(headers), List.copyOf(rows));
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new ApiException(ErrorCode.RULE_1002, "文件不是有效的 .xlsx（请使用导入模板另存为 .xlsx 后重试）");
        }
    }

    private static RawCell toRawCell(Cell cell) {
        if (cell == null) {
            return RawCell.blank();
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
        }
        return switch (type) {
            case STRING -> RawCell.text(cell.getStringCellValue());
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    LocalDate date = cell.getLocalDateTimeCellValue().toLocalDate();
                    yield RawCell.date(date);
                }
                yield RawCell.number(BigDecimal.valueOf(cell.getNumericCellValue()));
            }
            case BOOLEAN -> RawCell.text(Boolean.toString(cell.getBooleanCellValue()));
            default -> RawCell.blank();
        };
    }
}
