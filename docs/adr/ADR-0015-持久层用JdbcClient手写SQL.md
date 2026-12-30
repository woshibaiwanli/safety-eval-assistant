# ADR-0015：持久层改用 Spring `JdbcClient` + 手写参数化 SQL（替代 ADR-0003 的 MyBatis-Plus）

- 状态：已接受（替代 ADR-0003）
- 日期：2026-12-30
- 决策人：项目作者（M1 落地时的技术取舍，记录理由备查）

## 背景

规划基线（ADR-0003）是“MyBatis-Plus 单表 CRUD + 手写 SQL”。M1 真正落库时遇到三件事：

1. MyBatis-Plus 的 Boot 4 适配是 `mybatis-plus-spring-boot4-starter`（新产物），M0 只验证了能编译，未验证与 Boot 4.2.1 的自动装配/事务/命名策略在真实数据库上的行为；
2. M1 真正需要的 SQL（乐观锁 `UPDATE ... WHERE version=? RETURNING ...`、`ON CONFLICT` 幂等、`jsonb` 写入、动态条件查询、审计查询）全部是手写 SQL，BaseMapper 能省掉的只有 4 张表的 insert/select；
3. 手写 SQL 在本项目里同时是“可审计/可优化”的手段（索引是否命中一眼可见），多一套 ORM 映射规则反而增加排障面。

## 决策

- 移除 `mybatis-plus-spring-boot4-starter` 依赖；统一用 Spring 自带 `JdbcClient`（`spring-jdbc`，随 `spring-boot-starter-jdbc` 提供）+ 手写参数化 SQL（`:name` 命名参数）。
- 约定：所有 SQL 放 `*.infra.*Repository`；`jsonb` 列用 `CAST(:json AS jsonb)` 写入、`::text` 读出后由 `ObjectMapper` 解析；时间为 `timestamptz`，出参统一转 `+08:00` 的 ISO-8601；乐观锁一律 `UPDATE ... WHERE id=? AND version=? RETURNING ...`，0 行即冲突。
- 不引入 JPA/Hibernate、不引 jOOQ（保持依赖最小、SQL 透明）。

## 理由

- 去掉一个“能编译但没在真库上跑过”的中间层，M1 的 35 个数据库集成测试直接验证 SQL 本身；
- 代码更少、行为确定：没有懒加载、没有会话缓存、没有方言差异；
- 本项目的查询以多表 join、聚合、JSONB、部分唯一索引为主，ORM 优势场景占比低。

## 代价与风险

- 单表 CRUD 要手写 SQL（每表约 5–8 条语句），比 BaseMapper 多些样板；
- 没有自动分页插件：分页用 `LIMIT :limit OFFSET :offset` + `count(*)` 两条 SQL（本项目页大小 ≤50、演示数据量小，深分页问题在台账模块用 keyset 分页规避）；
- 没有自动 `created_at/updated_at` 填充：在 SQL 里显式 `now()`（避免隐式魔法）。
- 触发重新评估：若后续模块（M5 台账、M6 任务）出现大量同构 CRUD 明显拖慢交付，可仅在对应模块引入轻量映射，不改全局栈。

## 被否决的备选方案

- **继续用 MyBatis-Plus（原 ADR-0003）**：需先验证 Boot 4 starter 的运行时行为，收益仅是省 4 张表的 CRUD 样板，风险与收益不匹配。
- **JPA/Hibernate**：乐观锁 `RETURNING`、JSONB、部分唯一索引、PostgreSQL 特有语法都要绕回原生 SQL，且行为不透明。
- **jOOQ**：类型安全但需代码生成与 DSL 学习成本，对单人项目偏重。

## 影响范围

- `backend/pom.xml`（去 MyBatis-Plus，保留 `spring-boot-starter-jdbc`；新增 Caffeine 用于登录限速）；
- `*.infra.*Repository` 的写法约定；
- ADR-0003 状态改为“已替代（被 ADR-0015 替代）”，原文保留。
