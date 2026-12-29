# 安全评估助手（safety-eval-assistant）

面向安全管理体系评估员的 AI 辅助 Web 工具（练手项目）：围绕“查标准 → 解条款 → 写问题 → 定扣分 → 出整改”的真实流程，做一条**可溯源、可计算、可复核**的工作流，而不是一个会编法条的聊天机器人。

> **项目定位**：Java 全栈方向学生的单人练手项目；不会投入真实业务使用，演示数据自拟，但按“可上线”的工程标准规划、实现与验收。
>
> **当前状态：规划 v1.0 已完成，等待确认**。尚未编写任何业务代码，也尚未连接 GitHub 远程仓库。

## 先看什么

| 顺序 | 文档 | 内容 |
|---|---|---|
| 1 | [`docs/00-项目规划.md`](docs/00-项目规划.md) | 完整交付规划：目标范围、技术架构、目录结构、M0–M7 里程碑、WBS、假设/待确认、风险、验收、决策与权衡 |
| 2 | [`docs/01-需求修订说明.md`](docs/01-需求修订说明.md) | 原文核对结论与理由：20 项问题、修订处理、来源链接 |
| 3 | [`docs/02-需求规格说明-v1.0.md`](docs/02-需求规格说明-v1.0.md) | 修正后的需求基线，开发与验收以此为准 |
| 4 | [`docs/03-Git与GitHub单人工作流.md`](docs/03-Git与GitHub单人工作流.md) | 面向零团队经验：分支、提交、PR、远程同步、标签与常见坑 |

## 规划结论（一页版）

- **项目名与目录**：`D:/Java/aspire/safety-eval-assistant`。
- **核心修订**：原文多处标准版本/条款号/引文与公开文本不符，且存在编造事实、扣分算术不成立、绝对化承诺与“直连外部数据库”等问题。修订后改为：标准原文只来自已发布知识库；扣分只由规则引擎按规则表计算；AI 只做抽取、匹配、归类和文字组织；所有结论先经人工复核再入台账；默认只用自拟演示数据与公开题录，不提交真实内部标准。
- **技术基线**：Java 21 + Spring Boot 4.2.x + Spring MVC + Spring Security 7（会话 + CSRF）+ MyBatis-Plus + Flyway + PostgreSQL 16 + pgvector + Spring AI 2.1.x（OpenAI 兼容接口，可替换 Stub）；前端 Vue 3 + TypeScript + Vite + Element Plus + Pinia；单机 Docker Compose 部署；GitHub Actions CI。
- **范围**：MVP = M0–M3 + M5（知识库 + F1 匹配 + F3 规范化/扣分/复核台账 + F4 单条整改，约 33 人日）；F2 条款解读（M4，3 人日）为 MVP+；v1.0 = M0–M7（加 F2、F4 批量导入导出、部署与验收）。OCR、多行业、SSO、外部系统 API 对接放 P2。
- **排期假设**：单人，每周有效投入约 12 小时；基准约 44 人日（含 20% 缓冲约 53 人日），约 22–27 周；若每周 15–20 小时可压缩到 13–21 周。详见规划第 6 章。
- **本地仓库**：已初始化 `main` 分支并完成首次提交（`git log` 可见）；未配置 remote、未推送。
- **GitHub 远程**：等你提供仓库地址并确认规划后，再创建/关联空仓库、配置本机认证、首次推送并启用分支保护与 CI。

## 规划中的目录结构（M0 起逐步落地）

```text
safety-eval-assistant/
├── README.md
├── docs/                    # 规划、需求修订、ADR、API/运维/演示脚本（本阶段仅文档）
├── backend/                 # Spring Boot 4.2 + Java 21（M1 起）
├── frontend/                # Vue 3 + TypeScript + Vite（M1 起）
├── deploy/                  # Docker Compose、反向代理、备份脚本（M6/M7）
├── scripts/                 # 环境检查、演示数据、恢复演练脚本
├── .github/workflows/       # CI（M0 起）
├── .gitignore
├── .gitattributes
├── .editorconfig
└── .env.example             # M0 增加；真实 .env 永不入库
```

当前阶段只创建了 `docs/` 与仓库配置文件，没有业务代码目录，避免用空目录制造“已经开工”的错觉。

## 本机环境准备（确认方案后，M0 先做）

| 项 | 现状 | M0 动作 |
|---|---|---|
| JDK | 默认 `java` 为 1.8；`D:/Java/jdk21` 为 21.0.7 LTS | 项目固定用 JDK 21（`JAVA_HOME` 指向它，Maven 工具链/IDE 同步） |
| Maven | 3.9.4 已安装 | 提交 Maven Wrapper，统一版本 |
| Node | v22.23.4 / npm 10.9.9 | 满足 Vite 要求 |
| 数据库 | 本机有 MySQL 8.0.43；规划改用 PostgreSQL 16 + pgvector | 安装 Docker Desktop（推荐）并用 Compose 启动数据库 |
| Docker | 未安装 | M0 安装并验证 `docker compose version` |
| GitHub | 连接器账号可用；本机无 `gh` CLI | 远程阶段用 Git 命令行 + PAT/SSH；按需使用连接器 |

## 现在需要你做的事

1. 审阅规划，重点看 `docs/00-项目规划.md` 第 7 章“待确认项”和 `docs/01-需求修订说明.md` 的修订是否符合预期。
2. 回复最小确认集即可启动 M0：**D1 是否确认方案；D4 是否允许装 Docker Desktop；D5 GitHub 仓库地址/可见性（可稍后）；D6 是否只做陆上风电合成演示场景；D11 每周可投入小时数**。其余 D2/D3/D7–D10/D12–D18 未回复按默认方案执行。
3. 确认后我再开始 M0：工程脚手架、演示数据规格、CI 与本机环境验证；不会在你确认前写业务代码或推送远程。**不要在聊天里发 API Key、GitHub Token 或真实内部标准全文。**

## 许可

内部练习项目，暂未开放许可；公开仓库前需确认许可证与内容脱敏。
