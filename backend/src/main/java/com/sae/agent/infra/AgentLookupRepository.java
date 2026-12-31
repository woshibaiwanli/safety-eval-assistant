package com.sae.agent.infra;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Agent 审计所需的只读查询（操作人用户名）。
 *
 * <p>说明：projectId 存在性校验走 {@code com.sae.project.api.ProfileReadPort}（跨模块只读端口）；
 * 本类只补一个审计留痕要用的 app_user.username 查询（不引入项目/认证模块的内部实现）。</p>
 */
@Repository
public class AgentLookupRepository {

    private final JdbcClient jdbc;

    public AgentLookupRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 按用户 id 查用户名（审计 actorUsername 用）；不存在返回 empty。 */
    public Optional<String> findUsername(long userId) {
        return jdbc.sql("SELECT username FROM app_user WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .optional();
    }
}
