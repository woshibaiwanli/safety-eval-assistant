package com.sae.remediation.infra;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;

/**
 * 批量整改文件解析器（M6 F4-2，POI；m6-spec §2）：
 *
 * <ul>
 *   <li><b>xlsx 固定模板</b>（{@code GET /api/remediations/batch/template} 下载）：第一个工作表，第 1 行表头
 *       （列名宽松去空格匹配：问题单ID | 补充说明 | 覆盖责任部门 | 覆盖时限），其余为数据行。
 *       空文件/无表头/缺「问题单ID」列/0 数据行 → 400 SAE-REM-1001；数据行超过 200 → 400 SAE-REM-1002；</li>
 *   <li><b>docx 约定模板</b>：每个非空段落一条，约定 {@code 问题单ID：123；补充说明：…}
 *       （全角/半角冒号分号兼容；段落必须出现「问题单ID」关键字）；无关键字段落跳过并计入 warnings；
 *       0 条有效 → 400 SAE-REM-1001；识别段落超过 200 → 400 SAE-REM-1002。</li>
 * </ul>
 *
 * <p>只做格式与模板结构解析，不做业务校验（问题单存在性/归属等由 app 层用 {@code RemediationRowValidator} 判）。</p>
 */
public final class BatchFileParser {

    /** 数据行上限（超过 400 SAE-REM-1002）。 */
    public static final int MAX_DATA_ROWS = 200;

    public static final String FORMAT_XLSX = "XLSX";
    public static final String FORMAT_DOCX = "DOCX";

    private static final String ISSUE_ID_HEADER = "问题单ID";
    private static final String SUPPLEMENT_HEADER = "补充说明";
    private static final String OWNER_HEADER = "覆盖责任部门";
    private static final String DEADLINE_HEADER = "覆盖时限";
    private static final String DOCX_KEYWORD = "问题单ID";

    /** 一行解析结果：rowNo 为 Excel/段落 1 基行号；rawContent 为原始内容（错误报告回显用）。 */
    public record BatchRow(int rowNo, String issueIdText, String supplement, String ownerOverride,
                           String deadlineOverride, String rawContent) {
    }

    /** 解析结果：format = XLSX/DOCX；warnings 为可继续处理的非致命提示（如 Word 中被忽略的段落）。 */
    public record ParsedFile(String format, List<BatchRow> rows, List<String> warnings) {
    }

    private BatchFileParser() {
    }

    /** 按文件扩展名解析（xlsx/docx）。 */
    public static ParsedFile parse(String extension, byte[] bytes) {
        if ("docx".equalsIgnoreCase(extension)) {
            return parseDocx(bytes);
        }
        return parseXlsx(bytes);
    }

    // ------------------------------------------------------------------ xlsx

    private static ParsedFile parseXlsx(byte[] bytes) {
        try (Workbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (workbook.getNumberOfSheets() == 0) {
                throw emptyFileError("工作簿中没有工作表");
            }
            Sheet sheet = workbook.getSheetAt(0);
            Row headerRow = sheet.getRow(0);
            if (headerRow == null || headerRow.getLastCellNum() <= 0) {
                throw emptyFileError("缺少表头行（第 1 行），请使用批量整改模板");
            }
            DataFormatter formatter = new DataFormatter();
            int width = headerRow.getLastCellNum();
            List<String> headers = new ArrayList<>(width);
            for (int c = 0; c < width; c++) {
                Cell cell = headerRow.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                headers.add(cell == null ? "" : formatter.formatCellValue(cell).trim().replace(" ", ""));
            }
            int issueIdCol = indexOfHeader(headers, ISSUE_ID_HEADER);
            if (issueIdCol < 0) {
                throw emptyFileError("缺少「问题单ID」表头列，请使用批量整改模板");
            }
            int supplementCol = indexOfHeader(headers, SUPPLEMENT_HEADER);
            int ownerCol = indexOfHeader(headers, OWNER_HEADER);
            int deadlineCol = indexOfHeader(headers, DEADLINE_HEADER);

            List<BatchRow> rows = new ArrayList<>();
            int lastRow = sheet.getLastRowNum();
            for (int r = 1; r <= lastRow; r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                String issueId = cellText(row, issueIdCol, formatter);
                String supplement = cellText(row, supplementCol, formatter);
                String owner = cellText(row, ownerCol, formatter);
                String deadline = cellText(row, deadlineCol, formatter);
                if (issueId.isEmpty() && supplement.isEmpty() && owner.isEmpty() && deadline.isEmpty()) {
                    continue; // 整行全空：跳过
                }
                if (rows.size() >= MAX_DATA_ROWS) {
                    throw new ApiException(ErrorCode.REM_1002, "批量整改文件数据行超过 " + MAX_DATA_ROWS + " 行上限");
                }
                rows.add(new BatchRow(r + 1, issueId, supplement, owner, deadline, rawContent(issueId, supplement,
                        owner, deadline)));
            }
            if (rows.isEmpty()) {
                throw emptyFileError("未解析到任何数据行");
            }
            return new ParsedFile(FORMAT_XLSX, List.copyOf(rows), List.of());
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new ApiException(ErrorCode.REM_1001, "文件不是有效的 .xlsx，请使用批量整改模板另存为 .xlsx 后重试");
        }
    }

    private static String cellText(Row row, Integer col, DataFormatter formatter) {
        if (col == null || col < 0) {
            return "";
        }
        Cell cell = row.getCell(col, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        return cell == null ? "" : formatter.formatCellValue(cell).trim();
    }

    private static int indexOfHeader(List<String> headers, String name) {
        for (int i = 0; i < headers.size(); i++) {
            if (name.equals(headers.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /** 错误报告/预览回显的原始内容（非空列用 " | " 连接）。 */
    private static String rawContent(String... values) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append(" | ");
                }
                sb.append(v);
            }
        }
        return sb.toString();
    }

    private static ApiException emptyFileError(String detail) {
        return new ApiException(ErrorCode.REM_1001, "批量整改文件为空或没有有效内容：" + detail);
    }

    // ------------------------------------------------------------------ docx

    private static ParsedFile parseDocx(byte[] bytes) {
        List<BatchRow> rows = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int recognized = 0;
        int ignored = 0;
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                String text = paragraph == null ? "" : paragraph.getText();
                if (text == null || text.isBlank()) {
                    continue;
                }
                int keywordAt = text.indexOf(DOCX_KEYWORD);
                if (keywordAt < 0) {
                    ignored++;
                    continue;
                }
                recognized++;
                if (rows.size() >= MAX_DATA_ROWS) {
                    throw new ApiException(ErrorCode.REM_1002, "批量整改文件识别段落数超过 " + MAX_DATA_ROWS + " 行上限");
                }
                // 问题单ID：冒号后到全角/半角分号或段末
                String issueId = afterDelimiter(text, keywordAt + DOCX_KEYWORD.length());
                // 补充说明：可选段
                String supplement = "";
                int supplementAt = text.indexOf(SUPPLEMENT_HEADER);
                if (supplementAt >= 0) {
                    supplement = afterDelimiter(text, supplementAt + SUPPLEMENT_HEADER.length());
                }
                rows.add(new BatchRow(recognized, issueId, supplement, "", "", text.trim()));
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new ApiException(ErrorCode.REM_1001, "文件不是有效的 .docx，请检查后重新上传");
        }
        if (rows.isEmpty()) {
            throw new ApiException(ErrorCode.REM_1001, "Word 文档中未识别到任何'问题单ID：'段落，请改用 Excel 模板");
        }
        if (ignored > 0) {
            warnings.add("Word 模板解析到 " + (recognized + ignored) + " 个非空段落，其中 " + ignored
                    + " 段无法识别，已忽略（建议改用 Excel 模板）");
        }
        return new ParsedFile(FORMAT_DOCX, List.copyOf(rows), List.copyOf(warnings));
    }

    /** 取 from 之后的文本（跳过一个全角/半角冒号），到全角/半角分号或结尾为止。 */
    private static String afterDelimiter(String text, int from) {
        int i = from;
        while (i < text.length() && (text.charAt(i) == '：' || text.charAt(i) == ':')) {
            i++;
            break; // 只跳过一个冒号
        }
        int end = text.length();
        for (int j = i; j < text.length(); j++) {
            char c = text.charAt(j);
            if (c == '；' || c == ';') {
                end = j;
                break;
            }
        }
        return text.substring(i, end).trim();
    }
}
