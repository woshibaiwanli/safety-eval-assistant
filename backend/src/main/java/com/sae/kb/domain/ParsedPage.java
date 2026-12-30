package com.sae.kb.domain;

/**
 * 单页抽取结果。
 *
 * @param pageNo          页码（从 1 起）
 * @param text            该页文本（换行已统一为 \n；非空时保证以 \n 结尾，便于与全文拼接保持行边界）
 * @param charStartInDoc  该页文本在文档全文中起始字符偏移
 */
public record ParsedPage(int pageNo, String text, int charStartInDoc) {
}
