package com.sae.ai.domain;

/**
 * 提示词模板通用加载器（classpath 下 Markdown，首行元信息注释
 * {@code <!-- promptKey: xxx promptVersion: xxx@vN -->} 在加载时剥离）。
 *
 * <p>与 {@link PromptTemplates}（F1）同套路：类加载时读取一次，缺失/为空直接失败，
 * 避免静默降级成无提示词调用。</p>
 */
public final class MarkdownPromptTemplates {

    private final String promptKey;
    private final String promptVersion;
    private final String systemPrompt;

    private MarkdownPromptTemplates(String resource, String promptKey, String promptVersion) {
        this.promptKey = promptKey;
        this.promptVersion = promptVersion;
        this.systemPrompt = load(resource);
    }

    /** F3 要素抽取提示词（classpath:prompts/f3-extract/v1.md）。 */
    public static final String F3_EXTRACT_KEY = "f3-extract";
    public static final String F3_EXTRACT_VERSION = "f3-extract@v1";
    public static final MarkdownPromptTemplates F3_EXTRACT =
            new MarkdownPromptTemplates("prompts/f3-extract/v1.md", F3_EXTRACT_KEY, F3_EXTRACT_VERSION);

    /** F4 单条整改提示词（classpath:prompts/f4-remediate/v1.md）。 */
    public static final String F4_REMEDIATE_KEY = "f4-remediate";
    public static final String F4_REMEDIATE_VERSION = "f4-remediate@v1";
    public static final MarkdownPromptTemplates F4_REMEDIATE =
            new MarkdownPromptTemplates("prompts/f4-remediate/v1.md", F4_REMEDIATE_KEY, F4_REMEDIATE_VERSION);

    public String promptKey() {
        return promptKey;
    }

    public String promptVersion() {
        return promptVersion;
    }

    /** 系统提示正文（已去掉首行元信息注释与首尾空白）。 */
    public String systemPrompt() {
        return systemPrompt;
    }

    private static String load(String resource) {
        ClassLoader classLoader = MarkdownPromptTemplates.class.getClassLoader();
        try (java.io.InputStream in = classLoader.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("缺少提示词模板资源：" + resource);
            }
            String raw = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            String body = stripFirstLine(raw).strip();
            if (body.isEmpty()) {
                throw new IllegalStateException("提示词模板内容为空：" + resource);
            }
            return body;
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("读取提示词模板失败：" + resource, ex);
        }
    }

    /** 去掉首行元信息注释（首行以 {@code <!--} 开头时整行丢弃），与 PromptTemplates 同逻辑。 */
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
