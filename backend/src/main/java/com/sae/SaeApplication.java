package com.sae;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 安全评估助手后端入口（模块化单体）。
 *
 * <p>M0 仅建立空骨架与依赖探针；业务模块（common/auth/project/kb/retrieval/rule/issue/
 * remediation/batch/ai/file/audit）从 M1 起按里程碑逐个落地，每个模块内部按
 * {@code api -> app -> domain <- infra} 分层，边界由 ArchUnit 守护。</p>
 */
@SpringBootApplication
public class SaeApplication {

    public static void main(String[] args) {
        SpringApplication.run(SaeApplication.class, args);
    }
}
