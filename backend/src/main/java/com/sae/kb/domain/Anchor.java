package com.sae.kb.domain;

/**
 * 原文锚点：把条款定位回源文件某一页的抽取文本区间（0 基，end 开区间）。
 *
 * @param page        页码（从 1 起）
 * @param charStart   该页抽取文本内的起始字符偏移（含）
 * @param charEnd     该页抽取文本内的结束字符偏移（不含，恒大于 charStart）
 * @param clauseNoPath 条款号路径（解析结果即 clauseNo，如 5.2.1 或 第X条）
 * @param fileId      源文件 id 的字符串形式；合成数据可为 null
 */
public record Anchor(int page, int charStart, int charEnd, String clauseNoPath, String fileId) {
}
