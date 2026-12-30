# 变更记录（CHANGELOG）

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)；版本对应里程碑标签（`v0.0.1-m0`、`v0.1.0-m1` … `v1.0.0`）。

## [Unreleased]

## [0.1.0-m1] - 2026-12-30

### 新增

- 数据库与迁移：`compose.yaml`（`postgres` 用 `pgvector/pgvector:pg16`，仅绑定 `127.0.0.1`，带健康检查，卷 `sae-pgdata`）；Flyway `V1__auth_and_audit.sql`（`vector`/`pg_trgm` 扩展、`app_user`、`audit_event` 及索引）、`V2__project_and_profile.sql`（`enterprise_profile`、`project`、部分唯一索引）。
- 统一后端底座（`common`）：RFC 9457 Problem Details（`ProblemBodies` / `GlobalExceptionHandler` / `ProblemResponseWriter`，含 `code/traceId/fieldErrors/currentVersion`）、`ErrorCode` 枚举（AUTH/PROJ/SYS）、`PageQuery`/`PageResponse`（`pageSize` 1–50）、`IfMatch` 解析、`X-Request-Id → X-Trace-Id` 的 MDC 过滤器。
- 认证与安全（`auth`）：`GET /api/auth/csrf`、`POST /api/auth/login`、`GET /api/auth/me`、`POST /api/auth/change-password`、`POST /api/auth/logout`；BCrypt(12)；CSRF 双提交（Cookie `XSRF-TOKEN` + Header `X-XSRF-TOKEN`）；登录时废弃旧 session（会话固定防护）；`session_epoch` 每请求比对（改密/重置/停用/改角色后旧会话下一次请求即 401）；首登/重置后强制改密拦截（其余接口 403 AUTH-2002）；密码策略（12–72 字节、≥3 类字符、不得等于用户名/旧密码、内置弱口令表）；登录失败限速（Caffeine，按 `username|IP` 连续 5 次锁 15 分钟，429）；首次启动管理员初始化（`SAE_ADMIN_USERNAME`/`SAE_ADMIN_INITIAL_PASSWORD`，缺失或不合策略 fail fast，不把密码写日志）。
- 用户管理（仅 ADMIN）：`GET/POST /api/admin/users`、`PATCH /api/admin/users/{id}`、`POST /api/admin/users/{id}/reset-password`；禁止停用/降级当前登录管理员自己；敏感变更写审计并使旧会话失效；任何响应不回显密码或哈希。
- 项目与企业档案（`project`）：`GET/POST /api/projects`、`GET/PATCH /api/projects/{id}`、`GET/PUT /api/projects/{id}/enterprise-profile`；任何登录用户可维护（需求 4.6）；`If-Match` 乐观锁（409 PROJ-2002 + `currentVersion`）；项目编号唯一（409 PROJ-2003）；新建项目自动创建空档案；企业档案缺失项 `missingFields`（6 项）。
- 审计（`audit`）：`AuditRecorder` 同步写入（与业务同事务）+ `GET /api/audit-events`（ADMIN，按分类/类型/操作者/对象/日期分页查询，`detail` 为 JSON）。
- 字典与配置：`GET /api/meta/dictionaries`（9 组枚举的 `{code,label}`：问题/扣分/AI 状态、等级、来源、用途、降级原因、建议动作、时限）、`GET /api/meta/config`。
- 后端测试：`IntegrationTestBase`（Testcontainers `pgvector/pgvector:pg16`）、`TestApi`（真实 session + CSRF 生命周期）；`AuthFlowIT`(12)、`AdminUserIT`(10)、`ProjectIT`(10)、`AuditQueryIT`(3)、`PasswordPolicyTest`(6)、`LoginThrottleTest`(3)、`ProfileCompletenessTest`(3)、`ArchitectureTest`(9 条规则)、`OpenApiSnapshotTest`；共 57 个测试。
- 前端：`src/api/http.ts`（Problem Details 归一化、CSRF 自动携带与 3002 重取重放 1 次、401 回调、请求 ID）、`api/{auth,meta,projects}`、`stores/{auth,meta}`、`AppLayout`（STUB 横幅、用户菜单、不可关闭的强制改密弹窗）、`LoginView`、`ProjectsView`、`ProjectDetailView`（基本信息 + 企业档案表单、未保存提示、409 冲突重载）、`WorkbenchView` 骨架、`ForbiddenView`、`NotFoundView`、`ChangePasswordDialog`、`PageHeader`/`ErrorPanel`/`EmptyState`/`StringListEditor`、`styles/tokens.css`；Vitest 23 条。
- 文档：`docs/06-免费与安全基线.md`、`docs/07-DockerDesktop常用界面中英对照.md`、`docs/adr/ADR-0015-持久层用JdbcClient手写SQL.md`；`docs/05` 补 AUTH/PROJ/SYS 子码；README 快速开始改为真实可执行步骤。
- 工程：`.env.example` 更新（本地 DB 默认 `sae`、管理员示例强密码、`SAE_SESSION_COOKIE_SECURE`），后端启动自动读取 `.env`（`spring.config.import: optional:file:./.env[.properties]`）；`scripts/check-env.sh` 自动探测用户目录 Docker CLI 并区分未安装/未启动。

### 变更

- 持久层：移除 MyBatis-Plus，改用 Spring `JdbcClient` + 手写参数化 SQL（ADR-0015 替代 ADR-0003）；新增 Caffeine（登录限速）。
- Flyway 改用 `spring-boot-starter-flyway`（Boot 4 自动配置按模块拆分，只有 `flyway-core` 不会执行迁移）。
- CSRF 处理器由 XOR 掩码改为明文令牌：`GET /api/auth/csrf` 返回的 token 与 `Set-Cookie: XSRF-TOKEN` 完全一致（前端从 cookie 取值放请求头）。
- 移除 M0 的无数据库冒烟测试（改用真实数据库集成测试底座）；OpenAPI 快照测试改用 Testcontainers 上下文。
- 本机 Maven 全局镜像由 `http://` 改为 `https://`（未入库）；Docker Desktop 4.103 官方仅英文界面，不采用第三方汉化包。

### 修复（M0 → M1 过程中发现并修复）

- `OffsetDateTime` 时区换算方法名用错（应为 `withOffsetSameInstant`）。
- 登录限速单例在集成测试间互相污染 → 增加仅测试用的 `LoginThrottle.clear()`，每个用例前清空。
- `GET /api/auth/csrf` 曾返回 XOR 掩码令牌，与 cookie 值不一致（真实浏览器写请求必 403；MockMvc 用响应体伪造 cookie 掩盖了问题）→ 改明文处理器，并在 `AuthFlowIT` 增加“响应体 token == Set-Cookie 值”断言防回归。

### 已知限制（M1 时点）

- 会话与登录限速在单实例内存中（重启需重登、不可多实例；ADR-0009/0014，按规划触发条件再切换）。
- 管理员用户管理暂无前端页面（接口与审计已完成；`/admin/*` 页面计划在 M6）。
- 本地管理员初始密码示例 `ChangeMe#Init2026` 仅用于首次登录，登录后强制修改；生产部署前必须替换。
- M2（知识库/标准解析/规则库）尚未开始。

## [0.0.1-m0] - 2026-12-30

### 新增

- 工程骨架：`backend/`（Java 21 + Spring Boot 4.2.1 + Maven Wrapper 3.9.9）与 `frontend/`（Vue 3 + TypeScript + Vite + Element Plus + Pinia + Vue Router）。
- 依赖探针通过：Boot 4.2.1、Spring Security 7、MyBatis-Plus 3.5.19（boot4 starter）、Flyway + PostgreSQL 驱动、pgvector-java、Spring AI 2.1.1（OpenAI starter，模型自动装配已关闭）、springdoc 3.3.1、Resilience4j 2.4.0、PDFBox 3.0.8、POI 5.5.1、ArchUnit 1.5.1、Testcontainers 1.21.4。
- 后端最小能力：`GET /api/system/ai-config`（免登录返回 `{aiMode}`）；冒烟测试（不连库上下文加载）、ArchUnit 3 条起始规则、`OpenApiSnapshotTest` 与 `docs/api/openapi.json` 快照。
- 前端最小能力：首页骨架、`normalizeAiMode/isStubMode` 工具函数与 Vitest 用例；ESLint 9.x（flat config）、`vue-tsc` 类型检查、生产构建。
- 工程规范：`.env.example`、`scripts/check-env.sh`、`.github/workflows/ci.yml`（`backend` / `frontend` / `contract` 三个检查）。
- 文档：ADR-0001…ADR-0014 落档；`docs/05-错误码约定.md`；`docs/演示数据规格-v0.md`；黄金集初稿 `backend/src/test/resources/golden/golden-set.jsonl`。

### 决策与变更

- 仓库转为 Public，提交邮箱统一重写为 GitHub noreply；`main` 启用分支保护（需 PR、禁强推、禁删除、线性历史、含管理员）。
- Spring AI 的 OpenAI 自动装配在 STUB 模式下通过 `spring.ai.model.*=none` 关闭，避免缺 Key 启动失败；真实调用在 M3 由 `ai` 模块适配器接管。
- POI 采用 5.5.1（规划基线 5.x）；Boot 4.2.1 无 `spring-boot-starter-aop`，未引入（Resilience4j 不需要）。

### 已知限制（M0 时点）

- Docker Desktop 尚未装好（安装器需要管理员授权）；因此数据库容器、Testcontainers 集成测试与 Flyway 迁移在 M1 开始前补齐。
- 本机 `JAVA_HOME` 仍指向 Java 8；运行后端前需临时指定 `JAVA_HOME=D:/Java/jdk21`（见 README）。
- `scripts/check-env.sh`、M0 说明中的“CI 绿”以推送后 GitHub Actions 实际运行结果为准。
