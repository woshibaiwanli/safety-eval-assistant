package com.sae.kb.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 条款文本的规范化与哈希（纯 Java，domain 层可单测）。
 *
 * <p>口径：先 {@link #normalizeClauseText(String)}（统一换行为 \n、仅去首尾空白，不压缩中间空白，
 * 保持“逐字原文”），再做 UTF-8 的 SHA-256 十六进制小写摘要。演示数据脚本里的 text_hash 也按同一口径预计算。</p>
 */
public final class TextHashing {

    private TextHashing() {
    }

    /** 规范化条款正文：\r\n / \r → \n，去首尾空白（不压缩中间空白）。null 视为空串。 */
    public static String normalizeClauseText(String text) {
        if (text == null) {
            return "";
        }
        String unified = text.replace("\r\n", "\n").replace('\r', '\n');
        return unified.strip();
    }

    /** 对规范化后的文本求 SHA-256（UTF-8），返回 64 位小写十六进制。 */
    public static String sha256Hex(String text) {
        String normalized = text == null ? "" : normalizeClauseText(text);
        return hex(sha256(normalized.getBytes(StandardCharsets.UTF_8)));
    }

    /** 字节数组的 SHA-256 十六进制小写。 */
    public static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256(bytes));
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException ex) {
            // JDK 必带 SHA-256，走到这里说明运行环境异常
            throw new IllegalStateException("当前运行环境不支持 SHA-256", ex);
        }
    }
}
