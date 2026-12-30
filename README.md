# 安全评估助手（safety-eval-assistant）

面向安全管理体系评估员的 AI 辅助 Web 工具（练手项目）：围绕“查标准 → 解条款 → 写问题 → 定扣分 → 出整改”的真实流程，做一条**可溯源、可计算、可复核**的工作流，而不是一个会编法条的聊天机器人。

> **项目定位**：Java 全栈方向学生的单人练手项目；不会投入真实业务使用，演示数据自拟，但按“可上线”的工程标准规划、实现与验收。
>
> **当前状态**：规划 v1.0 已确认；**M0（工程基座，`v0.0.1-m0`）、M1（工程底座、认证与项目档案，`v0.1.0-m1`）与 M2（知识库、标准解析与规则库，`v0.2.0-m2`）已完成**（2026-12-30）。现在可以本地启动并登录：维护项目与企业档案；一键导入合成演示数据；上传/解析/校对/发布标准并维护评分规则。检索与问题单（M3 起）尚未开始。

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
| M1 工程底座、认证与项目档案 | `v0.1.0-m1` | 已完成（2026-12-30） |
| M2 知识库、标准解析与规则库 | `v0.2.0-m2` | **已完成（2026-12-30）** |
| M3 检索、F1 匹配与评测 | `v0.3.0-m3` | 未开始（下一步） |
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

**M2 已实现的能力**（细节见 [`CHANGELOG.md`](CHANGELOG.md)，验收映射见 [`docs/08-M2验收记录.md`](docs/08-M2验收记录.md)）：

- 数据库（Flyway `V3`–`V7`）：`file_object`、`standard_document` / `standard_version` / `kb_clause`、`kb_chunk`、`kb_chunk_embedding`（空表，M3 写入）、`scoring_rule`、`job` / `job_item`；全部带 CHECK、部分唯一索引与软删除。
- 文件（`file`）：`POST /api/files?kind=STANDARD_DOC|RULE_IMPORT`（扩展名/魔数、20MB、PDF 200 页、磁盘水位 90%、sha256 落盘）、元数据、鉴权下载（越权 404、`nosniff`、`no-store`、RFC 5987 文件名）。
- 标准知识库（`kb`）：题录/版本 CRUD、上传 + 异步解析（`KB_PARSE` 任务，PDFBox/POI 抽取、页码/字符偏移锚点、条款号/标题/强制属性初切，扫描件/加密/无结构 → `SAE-KB-2004`）、条款校对（编辑/拆分/合并/删除/批量标签，`If-Match` 乐观锁）、发布前校验（阻塞项定位到条款）、发布（不可变快照 + 切片 `kb_chunk` + 旧版本自动被替代）、停用/替代（影响预览 + 一次性确认令牌，不删数据只置状态）、重建切片（`KB_REINDEX`）、自定义标准 `未官方核验` 标识；草稿对评估员一律 404，废止后默认列表不返回。
- 评分规则（`rule`）：固定分/区间分/阶梯分三类规则 CRUD 与完整校验、发布版本（旧版自动 `DISABLED`，已发布/已停用不可原地改）、Excel 模板下载、导入预览（CREATE/UPDATE_DRAFT/NEW_VERSION/UNCHANGED + 逐行错误）与整批提交、评估员只读已发布当前版本。
- 批量任务底座（`batch`）：`job` 表 + 有界线程池、`FOR UPDATE SKIP LOCKED` 领取、租约 60s / 心跳 15s / 重试 ≤3、协作式取消、启动与定时回收、`JobHandler` SPI；`GET /api/jobs`、`GET /api/jobs/{id}`、`POST /api/jobs/{id}/cancel`。
- 演示数据（`demo`）：`POST /api/admin/demo/import` 一键幂等导入合成标准《陆上风电评估演示标准（合成）》（`SYN-LXFD-2026`，6 章 44 条 + 44 切片 + 合成锚点）、3 条已发布规则（`R-FIRE-001`、`R-FIRE-002`、`R-STEP-001`）、企业档案 `示范陆上风电场（合成）` 与项目 `SYN-WIND-001`。
- 前端：`/kb`（文档列表、新建题录、导入演示数据、未官方核验标签）、`/kb/:docId`（题录详情/编辑、版本列表、新建版本）、`/kb/versions/:id/review`（上传解析+任务轮询、条款校对/拆分/合并/批量标签、发布校验定位、发布、停用/替代、重建切片）、`/rules`（规则列表/表单/发布/停用/新建版本、Excel 导入对话框、仅 ADMIN）。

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
│       ├── audit/           # 审计写入与查询
│       ├── file/            # 上传校验、sha256 落盘、鉴权下载
│       ├── batch/           # job/job_item、租约/重试/取消、JobHandler SPI 与 worker
│       ├── kb/              # 标准题录/版本/条款/切片、解析、发布校验、停用/替代
│       ├── rule/            # 评分规则 CRUD、版本发布、Excel 模板与导入
│       └── demo/            # 合成演示数据一键导入（ADMIN）
│   └── src/main/resources/db/migration/   # Flyway V1–V7
│   └── src/main/resources/db/demo/        # 合成演示数据 SQL（demo-data.sql）
│   └── src/test/...         # 单元/架构/OpenAPI 快照 + Testcontainers 集成测试（共 217 个）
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

# 6) 准备演示数据（二选一）
#    a. 浏览器：以管理员登录后，进入左侧「知识库」→ 点击「导入演示数据」按钮；
#    b. 接口：POST /api/admin/demo/import（ADMIN + CSRF；可重复调用，幂等）
#    导入后「知识库」可见《陆上风电评估演示标准（合成）》44 条已发布条款（标“未官方核验”），
#    「规则库」可见 R-FIRE-001 / R-FIRE-002 / R-STEP-001 三条已发布规则，
#    「项目」可见 示范陆上风电场（合成） / SYN-WIND-001。
#    评估员账号可用管理员在 POST /api/admin/users 创建（角色 ASSESSOR），用于验证“只读已发布数据”。
```

> 初始管理员只在“库中没有任何用户”时创建一次；创建后建议删掉 `.env` 里的 `SAE_ADMIN_INITIAL_PASSWORD`。
> 接口文档（本地）：<http://localhost:8080/swagger-ui.html>（生产不暴露，M7 由 Nginx 不反代）。
> M2 新增页面：`/kb`（知识库）、`/kb/:docId`（题录详情与版本）、`/kb/versions/:versionId/review`（条款校对与发布）、`/rules`（规则库，仅 ADMIN；评估员访问跳 `/403`）。

## 测试与校验

```bash
# 后端：单元测试 + ArchUnit + OpenAPI 快照 + Testcontainers 集成测试（需要 Docker）
cd backend && ./mvnw -B verify
# 只跑部分测试：./mvnw -B -Dtest='KbParseIT,KbPublishIT,RuleIT,RuleImportIT' test

# 前端：ESLint + 类型检查 + Vitest 单测 + 生产构建
cd frontend && npm run lint && npm run typecheck && npm run test:unit && npm run build

# 改了接口后更新 OpenAPI 快照（提交 docs/api/openapi.json）
cd backend && ./mvnw -B -Dtest=OpenApiSnapshotTest -Dopenapi.write=true test
```

2026-12-30 本地结果（M2）：后端 **217 个测试全绿**（Surefire 单元/架构/OpenAPI 快照 105 + Failsafe 集成测试 112，全部集成测试跑在 Testcontainers 的真实 PostgreSQL 16 + pgvector 上；其中 `KbParseIT` 实测 20 页文本 PDF 从上传到解析完成约 1 秒，断言 < 10 秒）；前端 **89 个单测全绿**（10 个测试文件），lint/typecheck/build 通过；另用真实进程 + 打包 jar 做过 70 步端到端冒烟（演示数据导入幂等 → 题录/版本 → PDF 上传/解析/校对/拆分合并/发布校验/发布 → 评估员可见性与越权 404/403 → 停用预览与令牌 → 规则校验/发布/不可原地改/新版本/模板与 Excel 导入 → 文件下载与鉴权 → 审计）。M1 时点结果：后端 57 个测试全绿、前端 23 个单测全绿、15 步 curl 冒烟通过。

## 注意事项

1. 系统 `JAVA_HOME` 仍指向 Java 8（我没有擅自改，避免影响你其他项目）；跑后端前按上面临时设置即可。
2. **不要在聊天/仓库里放 API Key、GitHub Token、真实内部标准全文**；真实模型 Key 只放本机 `.env`（M3 才需要）。
3. 本机 DNS 可能把 `github.com` 解析到不可达 IP；我已用本地隧道完成推送。你自己 `git pull/push` 若超时，可在 `hosts` 加一行 `20.205.243.166 github.com`（需管理员权限），或告诉我来加。

## 许可

个人练习项目，暂未声明开源许可证；如需引用或复用请先联系作者。项目所用第三方软件/依赖的许可与费用清单见 [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md)。
