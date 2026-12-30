package com.sae.kb.domain;

/**
 * 解析失败异常（纯 Java，domain 层定义，由 app 层翻译成 SAE-KB-2004 的 JobPermanentException / 版本 parse_error）。
 *
 * <p>code 取值：ENCRYPTED（加密 PDF）、NO_TEXT（无可用文本，疑似扫描件）、NO_CLAUSE_PATTERN（未识别到条款结构）、
 * CORRUPT（文件损坏或不是有效 PDF/DOCX）。message 即面向用户的中文原因。</p>
 */
public class KbParseException extends RuntimeException {

    public static final String ENCRYPTED = "ENCRYPTED";
    public static final String NO_TEXT = "NO_TEXT";
    public static final String NO_CLAUSE_PATTERN = "NO_CLAUSE_PATTERN";
    public static final String CORRUPT = "CORRUPT";

    private final String code;

    public KbParseException(String code) {
        this(code, defaultMessage(code));
    }

    public KbParseException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** 解析失败口径（契约 §4.3，统一映射 SAE-KB-2004）的默认中文原因。 */
    public static String defaultMessage(String code) {
        if (ENCRYPTED.equals(code)) {
            return "PDF 已加密，无法解析；请上传未加密的文本型 PDF 或 DOCX";
        }
        if (NO_TEXT.equals(code)) {
            return "未提取到可用文本（可能是扫描件）；本版本不支持 OCR，请上传文本型 PDF/DOCX";
        }
        if (NO_CLAUSE_PATTERN.equals(code)) {
            return "未识别到条款结构；请确认文本包含“第X条”或“1.1”形式的条款编号";
        }
        return "文件已损坏或不是有效的 PDF/DOCX";
    }
}
