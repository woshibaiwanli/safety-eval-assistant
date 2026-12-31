package com.sae.file.api;

/** 文件用途分类（落 file_object.kind）。上传接口接受 STANDARD_DOC / RULE_IMPORT / REMEDIATION_BATCH。 */
public enum FileKind {
    /** 标准原文（PDF/DOCX），知识库上传。 */
    STANDARD_DOC,
    /** 规则导入模板（XLSX）。 */
    RULE_IMPORT,
    /** 批量整改导入文件（XLSX/DOCX，M6 F4-2；登录用户即可上传）。 */
    REMEDIATION_BATCH,
    /** 导出产物（后续里程碑）。 */
    EXPORT,
    /** 证据附件（后续里程碑）。 */
    EVIDENCE,
    /** 其他。 */
    OTHER
}
