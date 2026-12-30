package com.sae.kb.domain;

import java.util.List;

/**
 * 条款初切结果（解析阶段产出，尚未落库）。
 *
 * @param clauseNo         条款号（如 “第X条” 去掉分隔符后的 “第五条”，或编号 “5.2.1”）
 * @param title            标题（起始行去掉条款号与分隔符后的剩余文本，≤200 字）
 * @param textContent      条款正文（逐字包含标题行，尾部空白已去；单条款上限 20000 字）
 * @param sortNo           排序号（1 起）
 * @param mandatory        强制属性（启发式推断）
 * @param anchors          原文锚点（按页拆分，每页一个）
 * @param startOffsetInDoc 在文档全文中的起始偏移
 * @param endOffsetInDoc   在文档全文中的结束偏移（不含）
 */
public record ParsedClause(
        String clauseNo,
        String title,
        String textContent,
        int sortNo,
        Mandatory mandatory,
        List<Anchor> anchors,
        int startOffsetInDoc,
        int endOffsetInDoc) {

    public ParsedClause {
        anchors = anchors == null ? List.of() : List.copyOf(anchors);
    }
}
