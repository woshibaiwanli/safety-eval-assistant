package com.sae.file.infra;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 注册 {@link FileProperties}（配置绑定统一放在 infra 层）。 */
@Configuration
@EnableConfigurationProperties(FileProperties.class)
public class FileConfig {
}
