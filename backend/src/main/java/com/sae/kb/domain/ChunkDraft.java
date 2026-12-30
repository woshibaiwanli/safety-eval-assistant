package com.sae.kb.domain;

/**
 * 切片草稿（ChunkSplitter 的输出，尚未落库）。
 *
 * <p>{@code content} 恒等于 {@code textContent.substring(charStart, charEnd)}（偏移精确、不 trim），
 * 便于回溯高亮；{@code tokenCount} 用字符数近似（仅用于排序/统计，不用于计费）。</p>
 *
 * @param chunkNo       条款内切片序号（从 1 起）
 * @param content       切片原文
 * @param charStart     在条款 textContent 内的起始偏移（含）
 * @param charEnd       在条款 textContent 内的结束偏移（不含）
 * @param tokenCount    近似 token 数（= content.length()）
 * @param embeddingText 仅用于向量化的拼接文本（不进引文）
 */
public record ChunkDraft(int chunkNo, String content, int charStart, int charEnd, int tokenCount,
                         String embeddingText) {
}
