package com.sae.ai.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Locale;

/**
 * Stub 向量化（STUB 模式默认，无外网时也能给向量通道提供语义相近度信号）。
 *
 * <p>算法（确定性、无随机、无状态依赖，同样输入永远同向量）：</p>
 * <ol>
 *   <li>文本做 NFKC 归一 + 小写；</li>
 *   <li>提取“紧凑串”：去掉所有空白与标点，只保留字母/数字/CJK（按 code point 处理，支持扩展区汉字）；</li>
 *   <li>对每个 code point（unigram）：{@code bucket = sha256(modelId + "|u|" + cp) 前 4 字节大端无符号 % dim}，累加 +1.0；</li>
 *   <li>对每对相邻 code point（bigram）：{@code bucket = sha256(modelId + "|b|" + cp1 + cp2) 前 4 字节大端无符号 % dim}，累加 +2.0；</li>
 *   <li>累加后 L2 归一化为单位向量；空文本/无特征返回全 0 向量（cosine 记 0）。</li>
 * </ol>
 *
 * <p>线程安全：所有中间状态都在方法局部，{@link MessageDigest} 每次调用新建。</p>
 */
public final class StubEmbedding {

    private static final double UNIGRAM_WEIGHT = 1.0;
    private static final double BIGRAM_WEIGHT = 2.0;

    private final int dim;
    private final String modelId;

    public StubEmbedding(int dim, String modelId) {
        if (dim <= 0) {
            throw new IllegalArgumentException("向量维数必须大于 0：" + dim);
        }
        this.dim = dim;
        this.modelId = modelId == null ? "" : modelId;
    }

    public int dim() {
        return dim;
    }

    public String modelId() {
        return modelId;
    }

    /** 文本 → dim 维 L2 单位向量；空/无特征返回全 0 向量。 */
    public float[] embed(String text) {
        double[] acc = new double[dim];
        int[] codePoints = compactCodePoints(text);
        if (codePoints.length > 0) {
            MessageDigest digest = newSha256();
            for (int cp : codePoints) {
                acc[bucket(digest, "|u|", cp, -1)] += UNIGRAM_WEIGHT;
            }
            for (int i = 0; i + 1 < codePoints.length; i++) {
                acc[bucket(digest, "|b|", codePoints[i], codePoints[i + 1])] += BIGRAM_WEIGHT;
            }
        }
        double norm = 0.0;
        for (double v : acc) {
            norm += v * v;
        }
        norm = Math.sqrt(norm);
        float[] vector = new float[dim];
        if (norm > 0.0) {
            for (int i = 0; i < dim; i++) {
                vector[i] = (float) (acc[i] / norm);
            }
        }
        return vector;
    }

    /** 余弦相似度（两个同维向量；任一为全 0 时记 0）。 */
    public static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) {
            return 0.0;
        }
        double dot = 0.0;
        double na = 0.0;
        double nb = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        if (na == 0.0 || nb == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    /** NFKC + 小写后，只保留字母/数字/CJK 的 code point 序列（去空白与标点）。 */
    private static int[] compactCodePoints(String text) {
        if (text == null || text.isEmpty()) {
            return new int[0];
        }
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        int[] buffer = new int[normalized.length()];
        int size = 0;
        for (int i = 0; i < normalized.length(); ) {
            int cp = normalized.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                buffer[size++] = cp;
            }
        }
        int[] result = new int[size];
        System.arraycopy(buffer, 0, result, 0, size);
        return result;
    }

    /** 特征哈希桶：sha256(modelId + marker + cp1 [+ cp2]) 前 4 字节大端无符号 % dim。 */
    private int bucket(MessageDigest digest, String marker, int cp1, int cp2) {
        StringBuilder key = new StringBuilder(modelId.length() + 12);
        key.append(modelId).append(marker).appendCodePoint(cp1);
        if (cp2 >= 0) {
            key.appendCodePoint(cp2);
        }
        byte[] hash = digest.digest(key.toString().getBytes(StandardCharsets.UTF_8));
        long unsigned = ((long) (hash[0] & 0xFF) << 24)
                | ((long) (hash[1] & 0xFF) << 16)
                | ((long) (hash[2] & 0xFF) << 8)
                | (long) (hash[3] & 0xFF);
        return (int) (unsigned % dim);
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", ex);
        }
    }
}
