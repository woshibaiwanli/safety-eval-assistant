# 安全评估助手（safety-eval-assistant）

面向安全管理体系评估员的 AI 辅助 Web 工具（练手项目）：围绕“查标准 → 解条款 → 写问题 → 定扣分 → 出整改”的真实流程，做一条**可溯源、可计算、可复核**的工作流，而不是一个会编法条的聊天机器人。

> **项目定位**：Java 全栈方向学生的单人练手项目；不会投入真实业务使用，演示数据自拟，但按“可上线”的工程标准规划、实现与验收。
>
> **当前状态**：规划 v1.0 已确认；**M0（工程基座，`v0.0.1-m0`）与 M1（工程底座、认证与项目档案，`v0.1.0-m1`）已完成**（2026-12-30）。现在可以本地启动并登录、维护项目与企业档案；知识库/检索/问题单/整改等业务模块在 M2 起继续。

## 先看什么

| 顺序 | 文档 | 内容 |
|---|---|---|
| 1 | [`docs/00-项目规划.md`](docs/00-项目规划.md) | 完整交付规划：目标范围、技术架构、目录结构、M0–M7 里程碑、WBS、假设/待确认、风险、验收、决策与权衡 |
| 2 | [`docs/01-需求修订说明.md`](docs/01-需求修订说明.md) | 原文核对结论与理由：20 项问题、修订处理、来源链接 |
| 3 | [`docs/02-需求规格说明-v1.0.md`](docs/02-需求规格说明-v1.0.md) | 修正后的需求基线，开发与验收以此为准 |
| 4 | [`docs/03-Git与GitHub单人工作流.md`](docs/03-Git与GitHub单人工作流.md) | 面向零团队经验：分支、提交、PR、远程同步、标签与常见坑 |
| 5 | [`docs/04-测试与验收计划-v1.0.md`](docs/04-测试与验收计划-v1.0.md) | 34 条关键用例、AI 评测 105 条口径与公式、安全/性能清单、12 条发布门禁、两份 UAT 脚本 |
| 6 | [`docs/05-错误码约定.md`](docs/05-错误码约定.md) | Problem Details 响应形态、`SAE-<域>-<4位>` 命名规则与已落地码值（AUTH/PROJ/SYS 等） |
| 7 | [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md) | 免费/开源许可与费用清单、AI 成本护栏、依赖来源与密钥规则 |
| 8 | [`docs/07-DockerDesktop常用界面中英对照.md`](docs/07-DockerDesktop常用界面中英对照.md) | Docker Desktop 官方仅英文界面；常用菜单中英对照与命令 |
| 9 | [`docs/演示数据规格-v0.md`](docs/演示数据规格-v0.md) | 陆上风电合成演示场景：企业档案、合成标准条款、规则 `R-FIRE-001` 等、5 条演示问题 |
| 10 | [`docs/adr/README.md`](docs/adr/README.md) | ADR-0001…0015 索引（架构决策记录；ADR-0015 替代 ADR-0003） |
| 11 | [`CHANGELOG.md`](CHANGELOG.md) | 每个版本的变更记录 |

## 规划结论（一页版）

- **项目名与目录**：`D:/Java/aspire/safety-eval-assistant`。
- **核心原则**：标准原文只来自已发布知识库；扣分只由规则引擎按规则表计算；AI 只做抽取、匹配、归类和文字组织；所有结论先经人工复核再入台账；默认只用自拟演示数据。
- **技术基线**：Java 21 + Spring Boot 4.2.1 + Spring MVC + Spring Security 7（会话 + CSRF）+ Spring `JdbcClient` 手写 SQL（ADR-0015，M1 实测后替代 MyBatis-Plus）+ Flyway + PostgreSQL 16 + pgvector + Spring AI 2.1.1（OpenAI 兼容接口，可替换 Stub）；前端 Vue 3 + TypeScript + Vite + Element Plus + Pinia + Vue Router；单机 Docker Compose 部署；GitHub Actions CI。
- **范围**：MVP = M0–M3 + M5（知识库 + F1 匹配 + F3 规范化/扣分/复核台账 + F4 单条整改）；F2 条款解读（M4）为 MVP+；v1.0 = M0–M7。OCR、多行业、SSO、外部系统 API 对接放 P2。
- **排期**：不作硬约束（练手项目，按里程碑完成即可）；人日估算只用于任务拆分与裁剪顺序。
- **已确认决策（2026-12-29）**：D1 确认方案；D4 允许装 Docker Desktop；D5 代建并维护 GitHub 仓库；D6 只做陆上风电合成演示场景；D11 排期不设硬性期限。
- **成本与安全前提（2026-12-30）**：尽量使用免费软件/服务且靠谱、实用、安全——核心链路全部免费开源；AI 默认 `STUB` 零成本，真实模型调用只在确认供应商与日预算后于 M3 启用；不用第三方改包（含 Docker 汉化包）；详见 [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md)。
- **仓库**：公开仓库 [`woshibaiwanli/safety-eval-assistant`](https://github.com/woshibaiwanli/safety-eval-assistant)（Public）；`main` 已开分支保护（需 PR、禁强推、禁删除、线性历史、含管理员）；提交作者 `woshibaiwanli`，邮箱使用 GitHub noreply。

## 里程碑进度

| 里程碑 | 标签 | 状态 |
|---|---|---|
| M0 工程基座（骨架、依赖探针、CI、ADR、演示数据规格 v0） | `v0.0.1-m0` | 已完成（2026-12-30） |
| M1 工程底座、认证与项目档案 | `v0.1.0-m1` | **已完成（2026-12-30）** |
| M2 知识库与规则库 | `v0.2.0-m2` | 未开始（下一步） |
| M3 检索、F1 匹配与评测 | `v0.3.0-m3` | 未开始 |
| M4 F2 条款解读（MVP+） | `v0.4.0-m4` | 未开始 |
| M5 规范化/扣分/复核台账 + F4 单条（MVP 完成） | `v0.5.0-m5` | 未开始 |
| M6 F4 批量整改与异步任务 | `v0.6.0-m6` | 未开始 |
| M7 质量加固、部署与验收发布 | `v1.0.0` | 未开始 |

**M1 已实现的能力**（细节见 [`CHANGELOG.md`](CHANGELOG.md)）：

- 数据库基线：`compose.yaml`（`pgvector/pgvector:pg16`，只监听本机）+ Flyway `V1`（扩展/`app_user`/`audit_event`）+ `V2`（`enterprise_profile`/`project`）。
- 统一契约：RFC 9457 Problem Details（`code`/`traceId`/`fieldErrors`/`currentVersion`）、`SAE-<域>-<4位>` 错误码、`X-Trace-Id`、分页 `page/pageSize≤50`。
- 认证与安全：`/api/auth/csrf`、登录/登出/me/改密；CSRF 双提交（`XSRF-TOKEN` cookie + `X-XSRF-TOKEN` 头）；会话固定防护；`session_epoch` 即时踢旧会话；首登/重置后强制改密；密码策略；登录失败限速（5 次锁 15 分钟）；RBAC（ADMIN/ASSESSOR）。
- 用户管理（ADMIN）：列表/新建（临时密码）/改显示名与角色与状态/重置密码/停用；不能停用或降级自己。
- 项目与企业档案：任何登录用户可维护；`If-Match` 乐观锁（冲突 409 + `currentVersion`）；企业档案 6 项完整性 `missingFields`。
- 审计：登录成功/失败/限速/登出/改密、用户与项目与档案变更全部落 `audit_event`；ADMIN 可按分类/类型/操作者/对象/日期查询。
- 前端：`/login`、强制改密弹窗（不可关闭）、`/workbench` 骨架、`/projects`（筛选/分页/新建）、`/projects/:id`（基本信息 + 企业档案表单）、`/403`、`/404`；STUB 全局横幅；Axios 统一 Problem Details / CSRF 重取重放 / 401 处理。

## 当前目录结构

```text
safety-eval-assistant/
├── README.md
├── CHANGELOG.md
├── compose.yaml             # 本地开发数据库（postgres: pgvector/pgvector:pg16）；M6 补后端/Nginx
├── .env.example             # 环境变量样例（真实 .env 永不入库；后端启动时自动读取）
├── docs/                    # 规划、需求、测试、错误码、免费与安全基线、演示数据规格
│   ├── adr/                 # ADR-0001…0015
│   ├── api/openapi.json     # OpenAPI 快照（CI contract 检查）
│   └── requirements/        # 原文说明（原文不入库）
├── backend/                 # Java 21 + Spring Boot 4.2.1 + Maven Wrapper
│   ├── pom.xml
│   ├── mvnw / mvnw.cmd / .mvn/wrapper/
│   └── src/main/java/com/sae/
│       ├── common/          # Problem Details、错误码、分页、If-Match、TraceId
│       ├── auth/            # 认证/会话/CSRF/RBAC/用户管理/字典
│       ├── project/         # 项目与企业档案
│       └── audit/           # 审计写入与查询
│   └── src/main/resources/db/migration/   # Flyway V1–V2
│   └── src/test/...         # 单元/架构/OpenAPI 快照 + Testcontainers 集成测试（57 个）
├── frontend/                # Vue 3 + TS + Vite + Element Plus
│   ├── package.json / vite.config.ts / tsconfig.json / eslint.config.js
│   └── src/{api,stores,layouts,views,components,utils,types,styles,router}
├── scripts/check-env.sh     # 环境自检（JDK21/Node/Docker/Git）
└── .github/workflows/ci.yml # CI：backend / frontend / contract
```

## 快速开始（本地运行）

前置：Docker Desktop 已启动并显示 `Engine running`；本机 JDK 21（`D:/Java/jdk21`）、Node 22。

```bash
# 0) 后端需要 JDK 21（本机默认 java 是 1.8，先临时指定）
export JAVA_HOME=D:/Java/jdk21            # Git Bash；PowerShell 用 $env:JAVA_HOME="D:\Java\jdk21"
sh scripts/check-env.sh                   # 自检；Docker 守护进程必须运行中

# 1) 启动数据库（只起 postgres；数据卷 sae-pgdata 持久化）
docker compose up -d postgres

# 2) 生成本地配置（.env 已在 .gitignore；按需修改 SAE_ADMIN_INITIAL_PASSWORD 等）
cp .env.example .env

# 3) 启动后端（自动读取 .env；Flyway 建表；首次启动且无用户时创建初始管理员）
cd backend && ./mvnw spring-boot:run
# 或打包运行：./mvnw -B -DskipTests package && java -jar target/sae-backend-0.0.1-SNAPSHOT.jar

# 4) 另开一个终端启动前端（Vite 把 /api 代理到 http://localhost:8080）
cd frontend && npm ci && npm run dev      # 打开 http://localhost:5173

# 5) 登录
# 初始管理员：admin / ChangeMe#Init2026（来自 .env 的 SAE_ADMIN_INITIAL_PASSWORD）
# 首次登录会被强制改密（12–72 字节、至少 3 类字符、不等于用户名、非常见弱口令）
```

> 初始管理员只在“库中没有任何用户”时创建一次；创建后建议删掉 `.env` 里的 `SAE_ADMIN_INITIAL_PASSWORD`。
> 接口文档（本地）：<http://localhost:8080/swagger-ui.html>（生产不暴露，M7 由 Nginx 不反代）。

## 测试与校验

```bash
# 后端：单元测试 + ArchUnit + OpenAPI 快照 + 35 个 Testcontainers 集成测试（需要 Docker）
cd backend && ./mvnw -B verify
# 只跑集成测试：./mvnw -B -Dtest='AuthFlowIT,AdminUserIT,ProjectIT,AuditQueryIT' test

# 前端：ESLint + 类型检查 + Vitest 单测 + 生产构建
cd frontend && npm run lint && npm run typecheck && npm run test:unit && npm run build

# 改了接口后更新 OpenAPI 快照（提交 docs/api/openapi.json）
cd backend && ./mvnw -B -Dtest=OpenApiSnapshotTest -Dopenapi.write=true test
```

2026-12-30 本地结果：后端 **57 个测试全绿**（认证 12、用户管理 10、项目档案 10、审计 3、单元 12、架构 9、OpenAPI 快照 1；其中 35 个用 Testcontainers 跑在真实 PostgreSQL 16 + pgvector 上）；前端 **23 个单测全绿**，lint/typecheck/build 通过；另用真实进程 + curl 做过 15 步端到端冒烟（CSRF → 登录 → 强制改密 → 项目 CRUD/乐观锁 → 企业档案 → 审计 → 登出）。

## 注意事项

1. 系统 `JAVA_HOME` 仍指向 Java 8（我没有擅自改，避免影响你其他项目）；跑后端前按上面临时设置即可。
2. **不要在聊天/仓库里放 API Key、GitHub Token、真实内部标准全文**；真实模型 Key 只放本机 `.env`（M3 才需要）。
3. 本机 DNS 可能把 `github.com` 解析到不可达 IP；我已用本地隧道完成推送。你自己 `git pull/push` 若超时，可在 `hosts` 加一行 `20.205.243.166 github.com`（需管理员权限），或告诉我来加。

## 许可

个人练习项目，暂未声明开源许可证；如需引用或复用请先联系作者。项目所用第三方软件/依赖的许可与费用清单见 [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md)。
