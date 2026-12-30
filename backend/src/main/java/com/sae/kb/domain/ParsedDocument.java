package com.sae.kb.domain;

import java.util.List;

/**
 * 文档抽取结果：全文 = 各页文本首尾相接（页 start 偏移 = 之前各页长度之和）。
 *
 * @param pageCount 页数（DOCX 记 1）
 * @param fullText  全文（各页文本拼接）
 * @param pages     各页文本与起始偏移
 */
public record ParsedDocument(int pageCount, String fullText, List<ParsedPage> pages) {

    public ParsedDocument {
        pages = pages == null ? List.of() : List.copyOf(pages);
    }
}
