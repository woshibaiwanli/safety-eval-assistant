package com.sae.remediation.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.remediation.domain.CellSanitizer;
import com.sae.remediation.infra.BatchFileParser.BatchRow;
import com.sae.remediation.infra.BatchFileParser.ParsedFile;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;

/**
 * 批量整改文件解析器单元测试（m6-spec §5）：xlsx 两行/表头错/超 200 行/空；
 * docx 3 段 2 有效 1 无关键字/0 有效；公式注入防护（CellSanitizer 与解析器同包裁决一致）。
 */
class BatchFileParserTest {

    private static final String[] TEMPLATE_HEADERS =
            RemediationBatchXlsxWriter.TEMPLATE_HEADERS; // 问题单ID | 补充说明 | 覆盖责任部门 | 覆盖时限

    // ------------------------------------------------------------------ xlsx

    @Test
    void 解析xlsx两行数据并按表头宽松匹配() {
        byte[] bytes = xlsx(TEMPLATE_HEADERS, new String[][]{
                {"12", "灭火器已更换", "", ""},
                {"  13  ", "", "安全保卫部", "3 个工作日"}
        });
        ParsedFile parsed = BatchFileParser.parse("xlsx", bytes);
        assertThat(parsed.format()).isEqualTo("XLSX");
        assertThat(parsed.rows()).hasSize(2);
        BatchRow first = parsed.rows().get(0);
        assertThat(first.rowNo()).isEqualTo(2); // Excel 1 基行号（表头为第 1 行）
        assertThat(first.issueIdText()).isEqualTo("12");
        assertThat(first.supplement()).isEqualTo("灭火器已更换");
        assertThat(first.rawContent()).contains("12").contains("灭火器已更换");
        BatchRow second = parsed.rows().get(1);
        assertThat(second.issueIdText()).isEqualTo("13");
        assertThat(second.ownerOverride()).isEqualTo("安全保卫部");
        assertThat(second.deadlineOverride()).isEqualTo("3 个工作日");
        assertThat(parsed.warnings()).isEmpty();
    }

    @Test
    void 表头允许带空格与列顺序无关但缺问题单ID列报SAE_REM_1001() {
        byte[] ok = xlsx(new String[]{" 补充说明 ", "问题单 ID"}, new String[][]{{"备注", "7"}});
        ParsedFile parsed = BatchFileParser.parse("xlsx", ok);
        assertThat(parsed.rows()).hasSize(1);
        assertThat(parsed.rows().get(0).issueIdText()).isEqualTo("7");

        byte[] missing = xlsx(new String[]{"问题编号", "补充说明"}, new String[][]{{"1", "x"}});
        assertThatThrownBy(() -> BatchFileParser.parse("xlsx", missing))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1001));
    }

    @Test
    void 超过200数据行报SAE_REM_1002() {
        String[][] rows = new String[201][1];
        for (int i = 0; i < rows.length; i++) {
            rows[i][0] = String.valueOf(i + 1);
        }
        byte[] bytes = xlsx(new String[]{"问题单ID"}, rows);
        assertThatThrownBy(() -> BatchFileParser.parse("xlsx", bytes))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1002));
    }

    @Test
    void 空文件与无表头报SAE_REM_1001() {
        byte[] noSheets = new byte[0];
        assertThatThrownBy(() -> BatchFileParser.parse("xlsx", noSheets))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1001));
        // 只有数据没有表头行
        byte[] noHeader = xlsx(new String[0], new String[][]{{"1"}});
        assertThatThrownBy(() -> BatchFileParser.parse("xlsx", noHeader))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1001));
        // 表头存在但没有任何数据行
        byte[] noData = xlsx(new String[]{"问题单ID"}, new String[0][]);
        assertThatThrownBy(() -> BatchFileParser.parse("xlsx", noData))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1001));
        // 非 xlsx 字节流（魔数不符）
        assertThatThrownBy(() -> BatchFileParser.parse("xlsx", "not a workbook".getBytes()))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1001));
    }

    // ------------------------------------------------------------------ docx

    @Test
    void 解析docx三段两有效一无关键字并计入warnings() {
        byte[] bytes = docx(
                "问题单ID：12；补充说明：机舱灭火器已复检",
                "今日天气情况记录，与问题单无关",
                "问题单ID: 13；补充说明: 隐患已整改"); // 半角冒号兼容
        ParsedFile parsed = BatchFileParser.parse("docx", bytes);
        assertThat(parsed.format()).isEqualTo("DOCX");
        assertThat(parsed.rows()).hasSize(2);
        assertThat(parsed.rows().get(0).issueIdText()).isEqualTo("12");
        assertThat(parsed.rows().get(0).supplement()).isEqualTo("机舱灭火器已复检");
        assertThat(parsed.rows().get(1).issueIdText()).isEqualTo("13");
        assertThat(parsed.rows().get(1).supplement()).isEqualTo("隐患已整改");
        assertThat(parsed.warnings()).hasSize(1);
        assertThat(parsed.warnings().get(0)).contains("3 个非空段落").contains("1 段无法识别");
    }

    @Test
    void docx零有效段落报SAE_REM_1001且损坏文件同码() {
        byte[] noKeyword = docx("随便一段文字", "另一段记录");
        assertThatThrownBy(() -> BatchFileParser.parse("docx", noKeyword))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1001);
                    assertThat(ex.getMessage()).contains("问题单ID").contains("Excel");
                });
        assertThatThrownBy(() -> BatchFileParser.parse("docx", "not a docx".getBytes()))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1001));
    }

    @Test
    void docx段落超过200行报SAE_REM_1002() {
        String[] paragraphs = new String[201];
        for (int i = 0; i < paragraphs.length; i++) {
            paragraphs[i] = "问题单ID：" + (i + 1);
        }
        byte[] bytes = docx(paragraphs);
        assertThatThrownBy(() -> BatchFileParser.parse("docx", bytes))
                .isInstanceOfSatisfying(ApiException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.REM_1002));
    }

    // ------------------------------------------------------------------ 公式注入防护

    @Test
    void 单元格公式注入防护与ledger口径一致() {
        assertThat(CellSanitizer.sanitize("=SUM(A1)")).isEqualTo("'=SUM(A1)");
        assertThat(CellSanitizer.sanitize("+1")).isEqualTo("'+1");
        assertThat(CellSanitizer.sanitize("-1")).isEqualTo("'-1");
        assertThat(CellSanitizer.sanitize("@cmd")).isEqualTo("'@cmd");
        assertThat(CellSanitizer.sanitize("\ttab")).isEqualTo("'\ttab");
        assertThat(CellSanitizer.sanitize("正常文本")).isEqualTo("正常文本");
        assertThat(CellSanitizer.sanitize("")).isEmpty();
        assertThat(CellSanitizer.sanitize(null)).isNull();
    }

    // ------------------------------------------------------------------ 测试夹具

    /** 用 POI 生成 xlsx：headers 为第 1 行表头（空数组 = 无表头行），data 为数据行。 */
    private static byte[] xlsx(String[] headers, String[][] data) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("批量整改导入");
            if (headers.length > 0) {
                Row headerRow = sheet.createRow(0);
                for (int c = 0; c < headers.length; c++) {
                    headerRow.createCell(c).setCellValue(headers[c]);
                }
            }
            int offset = headers.length > 0 ? 1 : 0;
            for (int r = 0; r < data.length; r++) {
                Row row = sheet.createRow(offset + r);
                for (int c = 0; c < data[r].length; c++) {
                    row.createCell(c).setCellValue(data[r][c]);
                }
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("生成测试 xlsx 失败", ex);
        }
    }

    /** 用 POI 生成 docx：每个元素一个段落。 */
    private static byte[] docx(String... paragraphs) {
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String text : paragraphs) {
                XWPFParagraph p = document.createParagraph();
                p.createRun().setText(text);
            }
            document.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("生成测试 docx 失败", ex);
        }
    }
}
