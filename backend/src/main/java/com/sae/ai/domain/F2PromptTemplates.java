package com.sae.ai.domain;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * F2 条款解读提示词模板（classpath:prompts/f2-interpret/v1.md）。
 *
 * <p>与 {@link PromptTemplates} 同套路：文件首行是元信息注释
 * {@code <!-- promptKey: f2-interpret promptVersion: f2-interpret@v1 -->}，其余内容为系统提示正文。
 * 模板在类加载时读取一次（缺失/为空直接失败，避免静默降级成无提示词调用）。</p>
 */
public final class F2PromptTemplates {

    public static final String PROMPT_KEY = "f2-interpret";
    public static final String PROMPT_VERSION = "f2-interpret@v1";
    private static final String RESOURCE = "prompts/f2-interpret/v1.md";

    private static final F2PromptTemplates INSTANCE = load();

    private final String systemPrompt;

    private F2PromptTemplates(String systemPrompt) {
        this.systemPrompt = systemPrompt;
    }

    public static F2PromptTemplates get() {
        return INSTANCE;
    }

    public String promptKey() {
        return PROMPT_KEY;
    }

    public String promptVersion() {
        return PROMPT_VERSION;
    }

    /** 系统提示正文（已去掉首行元信息注释与首尾空白）。 */
    public String systemPrompt() {
        return systemPrompt;
    }

    private static F2PromptTemplates load() {
        ClassLoader classLoader = F2PromptTemplates.class.getClassLoader();
        try (InputStream in = classLoader.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("缺少提示词模板资源：" + RESOURCE);
            }
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            String body = stripFirstLine(raw).strip();
            if (body.isEmpty()) {
                throw new IllegalStateException("提示词模板内容为空：" + RESOURCE);
            }
            return new F2PromptTemplates(body);
        } catch (IOException ex) {
            throw new IllegalStateException("读取提示词模板失败：" + RESOURCE, ex);
        }
    }

    /** 去掉首行元信息注释（首行以 {@code <!--} 开头时整行丢弃）。 */
    private static String stripFirstLine(String raw) {
        String text = raw;
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        int newline = text.indexOf('\n');
        if (newline < 0) {
            return text.stripLeading().startsWith("<!--") ? "" : text;
        }
        String firstLine = text.substring(0, newline).stripLeading();
        return firstLine.startsWith("<!--") ? text.substring(newline + 1) : text;
    }
}
