package com.sae.ai.infra;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 注册 {@link AiProperties}（配置绑定统一放在 infra 层）。
 *
 * <p>Provider 的装配按 {@code sae.ai.mode} 条件化：{@code StubAiProvider}（STUB，缺省）与
 * {@code OpenAiCompatibleAiProvider}（REAL）各自用 {@code @Component + @ConditionalOnProperty} 注册，
 * 同一时刻只有一个 {@code AiProvider} Bean。</p>
 */
@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfig {
}
