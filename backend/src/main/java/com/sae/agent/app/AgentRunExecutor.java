package com.sae.agent.app;

import com.sae.agent.domain.AgentRunState;
import com.sae.agent.infra.AgentRunRepository;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/**
 * Agent 运行执行器：把一次 agent_run 提交到有界线程池 {@code agentRunExecutor} 异步执行。
 *
 * <p><b>安全上下文传播（m8-spec §3）</b>：提交时（HTTP 线程）捕获当前 {@link SecurityContext} 的 Authentication，
 * worker 线程新建空 SecurityContext 并只复制 Authentication → {@code SecurityContextHolder.setContext} → 执行
 * {@link AgentLoop#execute(long)} → {@code finally clearContext()}。工具因此以「发起用户」身份调用 retrieval /
 * interpret / ledger 等真实服务（这些服务内部 {@code currentUserProvider.requireCurrent()} 可用）。</p>
 *
 * <p><b>拒绝策略</b>：线程池队列满时 {@code executor.execute} 抛 {@link RejectedExecutionException}
 * （Spring 包装为 TaskRejectedException，同为其子类），异常直接抛给调用方 {@link AgentChatAppService} 处理。</p>
 */
@Service("agentRunLauncher")
public class AgentRunExecutor {

    private static final Logger log = LoggerFactory.getLogger(AgentRunExecutor.class);
    private static final int ERROR_MESSAGE_MAX = 500;

    private final ThreadPoolTaskExecutor executor;
    private final AgentLoop agentLoop;
    private final AgentRunRepository runRepo;

    public AgentRunExecutor(@Qualifier("agentRunExecutor") ThreadPoolTaskExecutor executor, AgentLoop agentLoop,
                            AgentRunRepository runRepo) {
        this.executor = executor;
        this.agentLoop = agentLoop;
        this.runRepo = runRepo;
    }

    /**
     * 提交一次运行（立即返回；实际执行在 worker 线程）。
     *
     * @param runId   运行 id
     * @param context 发起请求的 SecurityContext（HTTP 线程捕获；worker 只复制其中的 Authentication）
     * @throws RejectedExecutionException 队列已满 / 线程池已关闭（由调用方把运行标 FAILED 并返回 503）
     */
    public void submit(long runId, SecurityContext context) {
        Authentication authentication = context == null ? null : context.getAuthentication();
        executor.execute(() -> {
            SecurityContext workerContext = SecurityContextHolder.createEmptyContext();
            if (authentication != null) {
                workerContext.setAuthentication(authentication);
            }
            SecurityContextHolder.setContext(workerContext);
            try {
                agentLoop.execute(runId);
            } catch (Throwable t) {
                // 兜底：AgentLoop 自身已捕获业务异常；此处只处理连错误收尾都失败的极端情况
                log.error("Agent 执行器兜底捕获异常 runId=" + runId, t);
                failQuietly(runId, "执行异常：" + brief(t));
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
    }

    /**
     * 启动恢复：把服务重启前遗留的 PENDING/RUNNING 运行标记为 FAILED（SAE-AGENT-4004）。
     *
     * @return 被标记为失败的运行条数
     */
    public int recoverInterrupted() {
        int count = runRepo.recoverInterrupted();
        if (count > 0) {
            log.warn("启动恢复：{} 个未完成 Agent 运行已标记为失败（服务重启中断）", count);
        } else {
            log.info("启动恢复：未发现未完成的 Agent 运行");
        }
        return count;
    }

    /** 兜底把运行标为 FAILED（SAE-AGENT-5000）；只处理仍非终态的运行，失败仅记录日志。 */
    private void failQuietly(long runId, String message) {
        try {
            AgentRunRepository.RunRow run = runRepo.findById(runId).orElse(null);
            if (run == null || run.state().isTerminal()) {
                return;
            }
            String clipped = message.length() <= ERROR_MESSAGE_MAX ? message : message.substring(0, ERROR_MESSAGE_MAX);
            runRepo.finish(runId, AgentRunState.FAILED, null, AgentLoop.CODE_INTERNAL, clipped,
                    run.stepCount(), run.totalTokens(), null);
        } catch (RuntimeException ex) {
            log.error("Agent 执行器兜底标记运行失败也失败 runId=" + runId, ex);
        }
    }

    /** 应用关闭时关闭执行器（不等待未完成任务；遗留状态由下次启动恢复标记为 SAE-AGENT-4004）。 */
    @PreDestroy
    public void shutdown() {
        try {
            executor.shutdown();
        } catch (RuntimeException ex) {
            log.warn("关闭 Agent 执行器异常：{}", ex.getMessage());
        }
    }

    private static String brief(Throwable t) {
        String message = t.getMessage();
        if (message == null || message.isBlank()) {
            return t.getClass().getSimpleName();
        }
        String flat = message.replace('\n', ' ').strip();
        return flat.length() <= 300 ? flat : flat.substring(0, 300) + "…";
    }
}
