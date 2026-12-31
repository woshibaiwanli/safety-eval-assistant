package com.sae.ai.api;

/**
 * F3 要素抽取命令（调用方组装全部上下文，ai 层不查业务库）。
 *
 * @param inputText      用户原始口语输入（必填，非空）
 * @param profileSummary 企业档案摘要（可空）
 * @param clauseNoPath   上下文条款号路径（如"GB/T 33000-2016 §5.2"，可空，仅作上下文）
 */
public record F3ExtractCommand(String inputText, String profileSummary, String clauseNoPath) {
}
