package com.sae.ledger.infra;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 台账模块配置：启用 sae.ledger.* 配置属性绑定。 */
@Configuration
@EnableConfigurationProperties(LedgerProperties.class)
public class LedgerConfig {
}
