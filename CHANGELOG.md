# 变更记录（CHANGELOG）

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)；版本对应里程碑标签（`v0.0.1-m0`、`v0.1.0-m1` … `v1.0.0`）。

## [Unreleased]

### 新增

- `docs/06-免费与安全基线.md`：软件许可与费用清单、AI 成本护栏、依赖来源/密钥/数据安全规则、绝对不花钱的降级路线。
- `docs/07-DockerDesktop常用界面中英对照.md`：Docker Desktop 官方仅英文界面，提供常用菜单中英对照与命令速查（不使用第三方汉化包）。

### 变更

- `scripts/check-env.sh`：自动探测 `%LOCALAPPDATA%\Programs\DockerDesktop\resources\bin\docker.exe` 等常见安装位置，并区分“未安装”与“守护进程未启动”。
- 本机 Maven 全局镜像由 `http://` 改为 `https://`（原配置备份为 `settings.xml.bak-20261230`），避免依赖下载走明文。

### 说明

- Docker Desktop 4.103.0 已安装（用户级安装，WSL2 后端）；引擎需用户从开始菜单手动启动（命令沙箱无法代为启动）。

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
