package com.sae;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sae.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * OpenAPI 快照测试（CI 的 contract 检查）：/v3/api-docs 的输出必须与仓库里的 docs/api/openapi.json 一致。
 *
 * <p>M1 起使用与集成测试相同的 Testcontainers 上下文（真实 Spring 上下文 + 全部 Controller）。
 * 更新快照：{@code ./mvnw -B -Dtest=OpenApiSnapshotTest -Dopenapi.write=true test}，然后提交 docs/api/openapi.json。</p>
 */
class OpenApiSnapshotTest extends IntegrationTestBase {

    private static final Path SNAPSHOT = Path.of("..", "docs", "api", "openapi.json");

    @Test
    void openApiSnapshotMatchesCommittedFile() throws Exception {
        var response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        String generated = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8).trim();

        if (Boolean.getBoolean("openapi.write")) {
            Files.createDirectories(SNAPSHOT.toAbsolutePath().getParent());
            Files.writeString(SNAPSHOT, generated + System.lineSeparator(), StandardCharsets.UTF_8);
            return;
        }

        assertThat(Files.exists(SNAPSHOT))
                .as("docs/api/openapi.json 不存在；请用 -Dopenapi.write=true 生成并提交")
                .isTrue();
        String committed = Files.readString(SNAPSHOT, StandardCharsets.UTF_8).trim();
        assertThat(generated)
                .as("接口契约已变化：请评估是否为破坏性变更，并用 -Dopenapi.write=true 更新 docs/api/openapi.json")
                .isEqualTo(committed);
    }
}
