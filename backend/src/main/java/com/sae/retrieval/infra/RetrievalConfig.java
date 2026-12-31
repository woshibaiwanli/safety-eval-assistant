package com.sae.retrieval.infra;

import com.sae.retrieval.domain.Glossary;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

/**
 * 检索模块装配：启用 {@link RetrievalProperties} 并加载术语表 {@link Glossary}。
 *
 * <p>术语表资源（{@code sae.retrieval.glossary}，支持 {@code classpath:} 与 {@code file:} 前缀）缺失、读取失败或
 * 存在格式错误行时**启动失败**，并给出中文原因（fail fast，避免带着坏词表静默检索）。</p>
 */
@Configuration
@EnableConfigurationProperties(RetrievalProperties.class)
public class RetrievalConfig {

    private static final Logger log = LoggerFactory.getLogger(RetrievalConfig.class);

    @Bean
    public Glossary glossary(RetrievalProperties properties, ResourceLoader resourceLoader) {
        String location = properties.glossary();
        Resource resource = resourceLoader.getResource(location);
        if (!resource.exists()) {
            throw new IllegalStateException("检索术语表文件不存在：" + location
                    + "（请检查 sae.retrieval.glossary 配置，示例：classpath:retrieval/glossary.txt）");
        }
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("读取检索术语表失败：" + location + "（" + ex.getMessage() + "）", ex);
        }
        Glossary glossary = Glossary.parse(lines);
        if (!glossary.malformedLines().isEmpty()) {
            throw new IllegalStateException("检索术语表格式错误：" + location + " 第 " + glossary.malformedLines()
                    + " 行不符合 `词=别名1,别名2` 格式（或缺少别名）");
        }
        if (glossary.droppedEntries() > 0) {
            log.warn("检索术语表超过 {} 条，已忽略超出的 {} 条：{}", Glossary.MAX_ENTRIES, glossary.droppedEntries(),
                    location);
        }
        log.info("已加载检索术语表 {}：{} 条词条、{} 个词/别名", location, glossary.entryCount(),
                glossary.vocabulary().size());
        return glossary;
    }
}
