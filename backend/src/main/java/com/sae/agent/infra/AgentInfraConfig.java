package com.sae.agent.infra;

import com.sae.agent.app.AgentRunExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Agent 基础设施配置：
 *
 * <ul>
 *   <li>{@code agentRunExecutor} 有界线程池：core=max={@code sae.agent.worker-pool-size}，
 *       队列容量 {@code sae.agent.queue-capacity}，线程名前缀 {@code agent-run-}，拒绝策略 AbortPolicy
 *       （队列满时由 {@code AgentChatAppService} 捕获并把运行标 FAILED SAE-AGENT-4001 + 返回 503）；</li>
 *   <li>启动恢复：应用就绪后把服务重启前遗留的 PENDING/RUNNING 运行标记为 FAILED（SAE-AGENT-4004）。</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(AgentProperties.class)
public class AgentInfraConfig {

    @Bean(name = "agentRunExecutor")
    public ThreadPoolTaskExecutor agentRunExecutor(AgentProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.workerPoolSize());
        executor.setMaxPoolSize(properties.workerPoolSize());
        executor.setQueueCapacity(properties.queueCapacity());
        executor.setThreadNamePrefix("agent-run-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
        return executor;
    }

    /** 应用就绪后执行启动恢复（Agent 执行器自己的 @EventListener 等价形式；由容器在启动完成后触发）。 */
    @Bean
    public ApplicationListener<ApplicationReadyEvent> agentRunRecoveryListener(AgentRunExecutor runExecutor) {
        return event -> runExecutor.recoverInterrupted();
    }
}
