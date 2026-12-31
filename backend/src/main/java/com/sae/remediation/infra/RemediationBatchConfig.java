package com.sae.remediation.infra;

import com.sae.ai.api.AiGateway;
import com.sae.remediation.app.RemediationBatchAppService.AiGatewayBudget;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 批量整改装配（M6 F4-2）：把 {@link AiGateway} 的预算查询能力适配成本模块自有的窄端口
 * {@link AiGatewayBudget}（remediation 只读预算，不感知 ai 模块其余契约）。
 */
@Configuration
public class RemediationBatchConfig {

    @Bean
    public AiGatewayBudget remediationAiGatewayBudget(AiGateway gateway) {
        return new AiGatewayBudget() {
            @Override
            public int dailyCallLimit() {
                return gateway.dailyCallLimit();
            }

            @Override
            public long usedCallsToday() {
                return gateway.usedCallsToday();
            }
        };
    }
}
