# 安全评估助手（safety-eval-assistant）

面向安全管理体系评估员的 AI 辅助 Web 工具（练手项目）：围绕“查标准 → 解条款 → 写问题 → 定扣分 → 出整改”的真实流程，做一条**可溯源、可计算、可复核**的工作流，而不是一个会编法条的聊天机器人。

> **项目定位**：Java 全栈方向学生的单人练手项目；不会投入真实业务使用，演示数据自拟，但按“可上线”的工程标准规划、实现与验收。
>
> **当前状态**：规划 v1.0 已确认；**M0（工程基座）已完成**（版本标签 `v0.0.1-m0`），进入 M1。已有前后端空骨架、依赖探针、CI 与 ADR；**业务功能尚未开始**。

## 先看什么

| 顺序 | 文档 | 内容 |
|---|---|---|
| 1 | [`docs/00-项目规划.md`](docs/00-项目规划.md) | 完整交付规划：目标范围、技术架构、目录结构、M0–M7 里程碑、WBS、假设/待确认、风险、验收、决策与权衡 |
| 2 | [`docs/01-需求修订说明.md`](docs/01-需求修订说明.md) | 原文核对结论与理由：20 项问题、修订处理、来源链接 |
| 3 | [`docs/02-需求规格说明-v1.0.md`](docs/02-需求规格说明-v1.0.md) | 修正后的需求基线，开发与验收以此为准 |
| 4 | [`docs/03-Git与GitHub单人工作流.md`](docs/03-Git与GitHub单人工作流.md) | 面向零团队经验：分支、提交、PR、远程同步、标签与常见坑 |
| 5 | [`docs/04-测试与验收计划-v1.0.md`](docs/04-测试与验收计划-v1.0.md) | 34 条关键用例、AI 评测 105 条口径与公式、安全/性能清单、12 条发布门禁、两份 UAT 脚本 |
| 6 | [`docs/05-错误码约定.md`](docs/05-错误码约定.md) | Problem Details 响应形态、`SAE-<域>-<4位>` 命名规则与已冻结码值 |
| 7 | [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md) | 免费/开源许可与费用清单、AI 成本护栏、依赖来源与密钥规则 |
| 8 | [`docs/07-DockerDesktop常用界面中英对照.md`](docs/07-DockerDesktop常用界面中英对照.md) | Docker Desktop 官方仅英文界面；常用菜单中英对照与命令 |
| 9 | [`docs/演示数据规格-v0.md`](docs/演示数据规格-v0.md) | 陆上风电合成演示场景：企业档案、合成标准条款、规则 `R-FIRE-001` 等、5 条演示问题 |
| 10 | [`docs/adr/README.md`](docs/adr/README.md) | ADR-0001…0014 索引（架构决策记录） |
| 11 | [`CHANGELOG.md`](CHANGELOG.md) | 每个版本的变更记录 |

## 规划结论（一页版）

- **项目名与目录**：`D:/Java/aspire/safety-eval-assistant`。
- **核心原则**：标准原文只来自已发布知识库；扣分只由规则引擎按规则表计算；AI 只做抽取、匹配、归类和文字组织；所有结论先经人工复核再入台账；默认只用自拟演示数据。
- **技术基线**：Java 21 + Spring Boot 4.2.1 + Spring MVC + Spring Security 7（会话 + CSRF）+ MyBatis-Plus 3.5.19 + Flyway + PostgreSQL 16 + pgvector + Spring AI 2.1.1（OpenAI 兼容接口，可替换 Stub）；前端 Vue 3 + TypeScript + Vite + Element Plus + Pinia + Vue Router；单机 Docker Compose 部署；GitHub Actions CI。
- **范围**：MVP = M0–M3 + M5（知识库 + F1 匹配 + F3 规范化/扣分/复核台账 + F4 单条整改）；F2 条款解读（M4）为 MVP+；v1.0 = M0–M7。OCR、多行业、SSO、外部系统 API 对接放 P2。
- **排期**：不作硬约束（练手项目，按里程碑完成即可）；人日估算只用于任务拆分与裁剪顺序。
- **已确认决策（2026-12-29）**：D1 确认方案；D4 允许装 Docker Desktop；D5 代建并维护 GitHub 仓库；D6 只做陆上风电合成演示场景；D11 排期不设硬性期限。
- **成本与安全前提（2026-12-30）**：尽量使用免费软件/服务且靠谱、实用、安全——核心链路全部免费开源；AI 默认 `STUB` 零成本，真实模型调用只在确认供应商与日预算后于 M3 启用；不用第三方改包（含 Docker 汉化包）；详见 [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md)。
- **仓库**：公开仓库 [`woshibaiwanli/safety-eval-assistant`](https://github.com/woshibaiwanli/safety-eval-assistant)（Public）；`main` 已开分支保护（需 PR、禁强推、禁删除、线性历史、含管理员）；提交作者 `woshibaiwanli`，邮箱使用 GitHub noreply。

## 里程碑进度

| 里程碑 | 标签 | 状态 |
|---|---|---|
| M0 工程基座（骨架、依赖探针、CI、ADR、演示数据规格 v0） | `v0.0.1-m0` | 已完成（2026-12-30） |
| M1 工程底座、认证与项目档案 | `v0.1.0-m1` | 下一步（Docker Desktop 已安装，待从开始菜单启动并保持运行） |
| M2 知识库与规则库 | `v0.2.0-m2` | 未开始 |
| M3 检索、F1 匹配与评测 | `v0.3.0-m3` | 未开始 |
| M4 F2 条款解读（MVP+） | `v0.4.0-m4` | 未开始 |
| M5 规范化/扣分/复核台账 + F4 单条（MVP 完成） | `v0.5.0-m5` | 未开始 |
| M6 F4 批量整改与异步任务 | `v0.6.0-m6` | 未开始 |
| M7 质量加固、部署与验收发布 | `v1.0.0` | 未开始 |

## 当前目录结构

```text
safety-eval-assistant/
├── README.md
├── CHANGELOG.md
├── .env.example             # 环境变量样例（真实 .env 永不入库）
├── docs/                    # 规划、需求、测试、错误码、演示数据规格
│   ├── adr/                 # ADR-0001…0014
│   ├── api/openapi.json     # OpenAPI 快照（CI contract 检查）
│   └── requirements/        # 原文说明（原文不入库）
├── backend/                 # Java 21 + Spring Boot 4.2.1 + Maven Wrapper（M0 骨架）
│   ├── pom.xml
│   ├── mvnw / mvnw.cmd / .mvn/wrapper/
│   └── src/main|test/...    # 启动类、/api/system/ai-config、冒烟/ArchUnit/OpenAPI 快照测试
├── frontend/                # Vue 3 + TS + Vite + Element Plus（M0 骨架）
│   ├── package.json / vite.config.ts / tsconfig.json / eslint.config.js
│   └── src/...
├── scripts/check-env.sh     # 环境自检
└── .github/workflows/ci.yml # CI：backend / frontend / contract
```

## 快速开始

```bash
# 0) 后端需要 JDK 21（本机默认 java 是 1.8，先临时指定）
export JAVA_HOME=D:/Java/jdk21            # Git Bash；PowerShell 用 $env:JAVA_HOME="D:\Java\jdk21"

# 1) 环境自检（必需项失败会给出原因；Docker 缺失只是 WARN）
sh scripts/check-env.sh

# 2) 后端：编译 + 单元/切片/架构/OpenAPI 快照测试（M0 不需要数据库）
cd backend && ./mvnw -B verify            # Windows cmd/PowerShell：mvnw.cmd -B verify

# 3) 前端：lint + 类型检查 + 单测 + 构建
cd frontend && npm ci && npm run lint && npm run typecheck && npm run test:unit && npm run build

# 4) 改了接口后更新 OpenAPI 快照（提交 docs/api/openapi.json）
cd backend && ./mvnw -B -Dtest=OpenApiSnapshotTest -Dopenapi.write=true test
```

## 现在需要你做的事

1. **Docker Desktop 已装好，请从开始菜单启动并保持运行**（托盘鲸鱼图标为就绪状态）。装好后的那次启动是正常的，但之后它退出了；我所在的终端受沙箱限制，无法代为启动 Docker 引擎（启动时会写配置、调用 WSL，被沙箱拦住）。**你手动启动后告诉我一声，我就开始 M1**（数据库容器、Flyway 基线、认证与项目档案、Testcontainers 集成测试都要它）。界面只有英文（官方没有中文语言项），不建议装第三方汉化包；常用菜单对照见 [`docs/07-DockerDesktop常用界面中英对照.md`](docs/07-DockerDesktop常用界面中英对照.md)。
2. 是否把系统 `JAVA_HOME` 长期改为 `D:\Java\jdk21` 由你决定（我没擅自改，避免影响你其他 Java 8 项目）；不改为每次跑后端前临时设置即可。
3. 其余 D2/D3/D7–D10/D12–D18 未回复项按默认方案执行，有不同意见随时说。
4. **不要在聊天里发 API Key、GitHub Token 或真实内部标准全文**；真实 Key 只在 M3 前由你本人写进本机 `.env`。

## 许可

个人练习项目，暂未声明开源许可证；如需引用或复用请先联系作者。项目所用第三方软件/依赖的许可与费用清单见 [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md)。
