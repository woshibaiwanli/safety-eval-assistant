package com.sae.retrieval.support;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 检索集成测试用的 AiGateway 测试配置（仅 src/test；各检索 IT 用 {@code @Import(RetrievalTestAiConfig.class)} 引入）。
 *
 * <p>为什么需要：本 worktree 尚未合并 ai 模块（没有 AiGateway 实现 Bean），而 retrieval 编排与 KB_INDEX 处理器依赖它。
 * 合并 ai 后：真实 Stub 网关与这里的假网关同时存在，假网关 {@code @Primary} 覆盖之（仅对显式 @Import 本配置的测试类生效）；
 * 若要用真实 Stub 复核这些用例，运行加 {@code -Dsae.test.fake-ai=false} 即可关闭假网关（RetrievalDegradeIT 会因缺少假网关而跳过）。</p>
 */
@TestConfiguration
public class RetrievalTestAiConfig {

    @Bean
    @Primary
    @ConditionalOnProperty(name = "sae.test.fake-ai", havingValue = "true", matchIfMissing = true)
    public FakeAiGateway fakeAiGateway(JdbcClient jdbcClient) {
        return new FakeAiGateway(jdbcClient);
    }
}
