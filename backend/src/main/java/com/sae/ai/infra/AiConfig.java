package com.sae.ai.infra;

import com.sae.ai.infra.AiProperties.ResolvedProfile;
import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 注册 {@link AiProperties}（配置绑定统一放在 infra 层），并在启动时打印一行配置摘要与校验生效档案。
 *
 * <p>Provider 的装配按 {@code sae.ai.mode} 条件化：{@code StubAiProvider}（STUB，缺省）与
 * {@code OpenAiCompatibleAiProvider}（REAL）各自用 {@code @Component + @ConditionalOnProperty} 注册，
 * 同一时刻只有一个 {@code AiProvider} Bean。</p>
 *
 * <p>启动摘要只打印档案名、mode、模型名、base-url 的 host 与 apiKey 是否已配置，<b>绝不打印 Key 本身</b>；
 * 生效档案不存在 → 启动失败（中文原因）；REAL 且配置不完整（partial）→ 打 WARN 列出缺哪几项（不阻断启动）。</p>
 */
@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    public AiConfig(AiProperties props) {
        // 解析生效档案：chat-profile 指向不存在的档案时此处抛 IllegalStateException（启动失败）
        ResolvedProfile profile = props.resolveProfile();
        log.info("AI 配置摘要：profile={}，mode={}，chatModel={}，embeddingModel={}，baseUrlHost={}，apiKey已配置={}",
                profile.profileName(),
                props.mode(),
                profile.chatModel().isBlank() ? "（未配置）" : profile.chatModel(),
                profile.embeddingModel().isBlank() ? "（未配置）" : profile.embeddingModel(),
                hostOf(profile.baseUrl()),
                profile.apiKey().isBlank() ? "否" : "是");
        if (props.realMode() && profile.partial()) {
            List<String> missing = profile.missingFields();
            log.warn("AI REAL 模式配置不完整（profile={}），缺少：{}；请检查 .env 的 AI_BASE_URL / AI_API_KEY / 模型名，"
                    + "补齐前模型调用将降级为 AI_NOT_CONFIGURED", profile.profileName(), String.join("、", missing));
        }
    }

    /** 仅取 base-url 的 host（不打印路径/查询串，避免泄露任何凭据类信息）。 */
    static String hostOf(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return "（未配置）";
        }
        try {
            String host = URI.create(baseUrl.trim()).getHost();
            return host == null || host.isBlank() ? "（无法解析）" : host;
        } catch (IllegalArgumentException ex) {
            return "（无法解析）";
        }
    }
}
