package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.auth.api.SystemController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * M0 依赖探针：在不连接数据库的前提下，验证 Spring Boot 4.2.1 组合（Web/Security/Actuator/
 * springdoc/MyBatis-Plus/Flyway/Spring AI/Resilience4j）能完成装配并加载上下文。
 *
 * <p>带数据库的上下文与 Flyway 迁移验证从 M1 起用 Testcontainers（pgvector/pgvector:pg16）进行。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("smoke")
class SaeApplicationSmokeTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoadsWithoutDatabase() {
        assertThat(context.getBean(SystemController.class)).isNotNull();
        assertThat(context.getEnvironment().getProperty("sae.ai.mode")).isEqualTo("STUB");
    }
}
