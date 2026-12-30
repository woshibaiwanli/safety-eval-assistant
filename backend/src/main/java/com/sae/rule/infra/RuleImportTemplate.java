package com.sae.rule.infra;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 规则导入模板生成器（POI 内存生成 xlsx，不落盘）。
 *
 * <p>工作表 1「规则导入」：表头 16 列 + 3 行示例（R-FIRE-001 / R-FIRE-002 / R-STEP-001，可直接预览/导入）；
 * 工作表 2「填写说明」：逐列必填与取值说明。表头列名必须与 {@code RuleImportRowParser} 的映射保持一致。</p>
 */
public final class RuleImportTemplate {

    private static final String[] HEADERS = {
            "规则编码", "规则名称", "等级", "计分单位", "计算方式", "规则原文", "问题类型", "单位分值",
            "区间下限", "区间上限", "阶梯分档", "单条上限", "可叠加", "生效起始", "生效截止", "来源说明"
    };

    private static final String[][] EXAMPLES = {
            {"R-FIRE-001", "灭火器未按要求检查或失效（示例）", "一般", "每具", "固定分",
                    "每发现 1 具未按规定检查或已失效的灭火器计 1 分，单条问题上限 2 分（示例）。", "FIRE_EQUIPMENT",
                    "1", "", "", "", "2", "否", "", "", "示例数据，非真实扣分标准"},
            {"R-FIRE-002", "消防设施配置不足（示例）", "严重", "每具", "区间分",
                    "按缺失数量每具计 1–2 分，单条上限 2 分（示例）。", "FIRE_EQUIPMENT",
                    "", "1", "2", "", "2", "否", "", "", "示例数据，非真实扣分标准"},
            {"R-STEP-001", "同一问题重复出现（示例）", "严重", "每次", "阶梯分",
                    "第 1–2 次出现每次计 2 分，第 3 次及以上每次计 4 分，单条上限 4 分（示例）。", "REPEAT_ISSUE",
                    "", "", "", "1-2:2;3-:4", "4", "否", "", "", "示例数据，非真实扣分标准"}
    };

    private static final String[][] GUIDE = {
            {"规则编码", "必填", "大写字母、数字、-、_ 组成，2–64 位，以大写字母或数字开头；编码已存在时：有草稿则更新草稿，否则新建下一版本草稿"},
            {"规则名称", "必填", "不超过 200 字"},
            {"等级", "必填", "一般 / 严重 / 重大（或 GENERAL / SERIOUS / CRITICAL）"},
            {"计分单位", "必填", "每具 / 每处 / 每项 / 每次 / 每人（或 PER_ITEM / PER_PLACE / PER_POINT / PER_TIME / PER_PERSON）"},
            {"计算方式", "必填", "固定分 / 区间分 / 阶梯分（或 FIXED / RANGE / STEP）"},
            {"规则原文", "可选", "不超过 5000 字"},
            {"问题类型", "可选", "不超过 64 字，如 FIRE_EQUIPMENT"},
            {"单位分值", "计算方式=固定分 时必填", "非负数，最多两位小数；固定分不能填写区间与阶梯列"},
            {"区间下限", "计算方式=区间分 时必填", "非负数，且不大于区间上限；区间分不能填写单位分值与阶梯列"},
            {"区间上限", "计算方式=区间分 时必填", "非负数"},
            {"阶梯分档", "计算方式=阶梯分 时必填", "文本语法 1-2:2;3-:4（3- 或 3+ 表示无上限），或 JSON 数组 [{\"from\":1,\"to\":2,\"points\":2},{\"from\":3,\"to\":null,\"points\":4}]；1–20 档，按起始值升序且区间不重叠，仅最后一档可不设上限；阶梯分不能填写单位分值与区间列"},
            {"单条上限", "可选", "非负数，最多两位小数"},
            {"可叠加", "可选", "是 / 否（默认 否）"},
            {"生效起始", "可选", "日期，如 2026-01-01（支持 Excel 日期单元格）"},
            {"生效截止", "可选", "日期，如 2026-12-31，不得早于生效起始"},
            {"来源说明", "可选", "不超过 500 字"},
            {"填写须知", "", "整行空白自动跳过；第 1 行必须是表头且列名不可修改；数据行最多 2000 行；任一行存在错误时整批不导入"},
            {"导入流程", "", "先上传文件（kind=RULE_IMPORT）→ 预览（commit=false）→ 确认无误后提交（commit=true）"}
    };

    private RuleImportTemplate() {
    }

    /** 生成模板 xlsx 字节。 */
    public static byte[] build() {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headerStyle = workbook.createCellStyle();
            Font bold = workbook.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);
            headerStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            Sheet dataSheet = workbook.createSheet("规则导入");
            Row headerRow = dataSheet.createRow(0);
            for (int c = 0; c < HEADERS.length; c++) {
                headerRow.createCell(c).setCellValue(HEADERS[c]);
                headerRow.getCell(c).setCellStyle(headerStyle);
                dataSheet.setColumnWidth(c, (c == 1 || c == 5) ? 34 * 256 : 14 * 256);
            }
            for (int r = 0; r < EXAMPLES.length; r++) {
                Row row = dataSheet.createRow(r + 1);
                for (int c = 0; c < EXAMPLES[r].length; c++) {
                    row.createCell(c).setCellValue(EXAMPLES[r][c]);
                }
            }
            dataSheet.createFreezePane(0, 1);

            Sheet guideSheet = workbook.createSheet("填写说明");
            Row guideHeader = guideSheet.createRow(0);
            guideHeader.createCell(0).setCellValue("列名");
            guideHeader.createCell(1).setCellValue("是否必填");
            guideHeader.createCell(2).setCellValue("说明");
            for (int c = 0; c < 3; c++) {
                guideHeader.getCell(c).setCellStyle(headerStyle);
            }
            guideSheet.setColumnWidth(0, 16 * 256);
            guideSheet.setColumnWidth(1, 24 * 256);
            guideSheet.setColumnWidth(2, 90 * 256);
            for (int r = 0; r < GUIDE.length; r++) {
                Row row = guideSheet.createRow(r + 1);
                for (int c = 0; c < GUIDE[r].length; c++) {
                    row.createCell(c).setCellValue(GUIDE[r][c]);
                }
            }

            workbook.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("生成规则导入模板失败", ex);
        }
    }
}
