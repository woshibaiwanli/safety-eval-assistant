package com.sae.retrieval.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 检索配置（sae.retrieval.*，见 application.yml）。阈值类参数由主理人用黄金集校准后写回 yml 默认值。
 *
 * <p>glossary 以字符串保存资源位置（{@code classpath:...} / {@code file:...} / 普通路径），由
 * {@link RetrievalConfig} 用 ResourceLoader 解析加载（支持 classpath 与 file 两种前缀）。</p>
 *
 * <p>构造器兜底：整数类参数缺失/≤0 时回落到契约默认值；topK 与 candidateLimit 夹在 1–8（F1 重排候选上限 8 条）。</p>
 */
@ConfigurationProperties(prefix = "sae.retrieval")
public record RetrievalProperties(
        int keywordTopN,
        int vectorTopN,
        int rrfK,
        int defaultTopK,
        int maxTopK,
        int candidateLimit,
        double embeddingWeight,
        double keywordWeight,
        double minEvidenceScore,
        double top1CosineFloor,
        String glossary) {

    public RetrievalProperties {
        if (keywordTopN <= 0) {
            keywordTopN = 40;
        }
        if (vectorTopN <= 0) {
            vectorTopN = 40;
        }
        if (rrfK <= 0) {
            rrfK = 60;
        }
        if (maxTopK <= 0 || maxTopK > 8) {
            maxTopK = 8;
        }
        if (defaultTopK <= 0) {
            defaultTopK = Math.min(5, maxTopK);
        }
        if (defaultTopK > maxTopK) {
            defaultTopK = maxTopK;
        }
        if (candidateLimit <= 0 || candidateLimit > 8) {
            candidateLimit = 8;
        }
        if (glossary == null || glossary.isBlank()) {
            glossary = "classpath:retrieval/glossary.txt";
        }
    }
}
