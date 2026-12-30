# ADR-0003：持久层采用 MyBatis-Plus（单表 CRUD）+ 手写 SQL（检索/统计/批量）

- 状态：已替代（被 ADR-0015 替代：M1 落地实测后改用 Spring `JdbcClient` + 手写 SQL）
- 日期：2026-12-30
- 决策人：项目作者

## 背景
需要快速写单表 CRUD，又要对复杂的检索融合、统计、幂等插入（`ON CONFLICT DO NOTHING RETURNING`）、租约领取（`FOR UPDATE SKIP LOCKED`）有完全控制。

## 决策
单表 CRUD 用 MyBatis-Plus（`mybatis-plus-spring-boot4-starter` 3.5.19）；复杂 SQL 一律手写 Mapper XML/注解；M0 探针已确认该 starter 在 Spring Boot 4.2.1 下可解析与编译。

## 理由
- 单表省样板；复杂 SQL 可控可审查，避免 ORM 生成不可预期的 SQL。

## 代价与风险
- 两套访问方式的心智成本：约定“多表/检索/统计/批量/锁一律手写 SQL，其余可用 BaseMapper”。
- 若 MyBatis-Plus 的 Boot 4 starter 后续不兼容，可退回 Spring JDBC/MyBatis 手动配置（成本约 0.5 人日）。

## 被否决的备选方案
- 纯 Spring Data JDBC / JdbcClient：复杂 SQL 与分页要手写更多。
- JPA/Hibernate：检索与 JSONB 查询不顺手，行为不透明。

## 影响范围
`infra` 层的 Mapper、`application.yml` 的 MyBatis-Plus 配置、测试数据清理脚本。
