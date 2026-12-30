package com.sae.batch.infra;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 注册 {@link JobProperties}（配置绑定统一放在 infra 层）。 */
@Configuration
@EnableConfigurationProperties(JobProperties.class)
public class BatchConfig {
}
