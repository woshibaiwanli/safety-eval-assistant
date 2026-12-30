package com.sae.demo.api;

/**
 * 一键导入合成演示数据的结果（作为 {@code POST /api/admin/demo/import} 的响应体）。
 *
 * <p>计数字段是脚本执行后在当前事务内实时统计得到的：documents=演示标准题录数、versions=其版本文数、
 * clauses=条款数、chunks=切片数、rules=三条演示规则中未删除的行数、projects=演示项目数。
 * 重复导入会按自然键清理旧演示数据后重建，因此计数保持稳定。</p>
 *
 * <p>{@code imported} 恒为 true（只有在导入成功时才返回本记录）；{@code note} 为固定的合成数据声明，
 * 便于前端直接展示给用户，提醒数据并非真实标准。</p>
 */
public record DemoImportResult(
        boolean imported,
        int documents,
        int versions,
        int clauses,
        int chunks,
        int rules,
        int projects,
        String note) {

    /** 合成演示数据的固定提示文案（前端展示与审计摘要共用）。 */
    public static final String SYNTHETIC_NOTE = "合成演示数据，不含任何真实内部标准";

    public static DemoImportResult success(int documents, int versions, int clauses, int chunks,
                                           int rules, int projects) {
        return new DemoImportResult(true, documents, versions, clauses, chunks, rules, projects, SYNTHETIC_NOTE);
    }
}
