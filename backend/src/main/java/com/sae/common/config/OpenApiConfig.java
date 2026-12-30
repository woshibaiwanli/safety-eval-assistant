package com.sae.common.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 元信息：docs/api/openapi.json 由 CI 的 contract 检查强制与实现保持一致。
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI saeOpenApi() {
        return new OpenAPI().info(new Info()
                .title("安全评估助手 API")
                .version("0.1.0-m1")
                .description("统一前缀 /api；成功 2xx + 资源体，失败 application/problem+json（RFC 9457 + code + traceId + fieldErrors）。"
                        + "M1 已实现认证/CSRF/RBAC、用户管理、项目与企业档案、审计查询；其余模块按里程碑加入。"));
    }
}
