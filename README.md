# 安全评估助手（safety-eval-assistant）

面向安全管理体系评估员的 AI 辅助 Web 工具（练手项目）：围绕“查标准 → 解条款 → 写问题 → 定扣分 → 出整改”的真实流程，做一条**可溯源、可计算、可复核**的工作流，而不是一个会编法条的聊天机器人。

> **项目定位**：Java 全栈方向学生的单人练手项目；不会投入真实业务使用，演示数据自拟，但按“可上线”的工程标准规划、实现与验收。
>
> **当前状态：规划 v1.0 已确认（2026-12-29），已创建 GitHub 私有仓库并推送 `main`，下一步 M0**。尚未编写任何业务代码。

## 先看什么

| 顺序 | 文档 | 内容 |
|---|---|---|
| 1 | [`docs/00-项目规划.md`](docs/00-项目规划.md) | 完整交付规划：目标范围、技术架构、目录结构、M0–M7 里程碑、WBS、假设/待确认、风险、验收、决策与权衡 |
| 2 | [`docs/01-需求修订说明.md`](docs/01-需求修订说明.md) | 原文核对结论与理由：20 项问题、修订处理、来源链接 |
| 3 | [`docs/02-需求规格说明-v1.0.md`](docs/02-需求规格说明-v1.0.md) | 修正后的需求基线，开发与验收以此为准 |
| 4 | [`docs/03-Git与GitHub单人工作流.md`](docs/03-Git与GitHub单人工作流.md) | 面向零团队经验：分支、提交、PR、远程同步、标签与常见坑 |
| 5 | [`docs/04-测试与验收计划-v1.0.md`](docs/04-测试与验收计划-v1.0.md) | 34 条关键用例、AI 评测 105 条口径与公式、安全/性能清单、12 条发布门禁、两份 UAT 脚本 |

## 规划结论（一页版）

- **项目名与目录**：`D:/Java/aspire/safety-eval-assistant`。
- **核心修订**：原文多处标准版本/条款号/引文与公开文本不符，且存在编造事实、扣分算术不成立、绝对化承诺与“直连外部数据库”等问题。修订后改为：标准原文只来自已发布知识库；扣分只由规则引擎按规则表计算；AI 只做抽取、匹配、归类和文字组织；所有结论先经人工复核再入台账；默认只用自拟演示数据与公开题录，不提交真实内部标准。
- **技术基线**：Java 21 + Spring Boot 4.2.x + Spring MVC + Spring Security 7（会话 + CSRF）+ MyBatis-Plus + Flyway + PostgreSQL 16 + pgvector + Spring AI 2.1.x（OpenAI 兼容接口，可替换 Stub）；前端 Vue 3 + TypeScript + Vite + Element Plus + Pinia；单机 Docker Compose 部署；GitHub Actions CI。
- **范围**：MVP = M0–M3 + M5（知识库 + F1 匹配 + F3 规范化/扣分/复核台账 + F4 单条整改，约 33 人日）；F2 条款解读（M4，3 人日）为 MVP+；v1.0 = M0–M7（加 F2、F4 批量导入导出、部署与验收）。OCR、多行业、SSO、外部系统 API 对接放 P2。
- **排期假设**：基准约 44 人日（含 20% 缓冲约 53 人日），12 小时/周约 22–27 周——仅作任务拆分与裁剪顺序的参考；**排期不作硬约束**（练手项目，按里程碑完成即可）。详见规划第 6 章。
- **已确认决策（2026-12-29）**：D1 确认方案；D4 允许装 Docker Desktop；D5 由主理人代建并维护 GitHub 私有仓库；D6 只做陆上风电合成演示场景；D11 排期不设硬性期限。其余未回复项按默认方案执行。
- **本地仓库**：`main` 分支已初始化；提交作者统一为 `woshibaiwanli`；`origin` 指向 GitHub。
- **GitHub 远程**：私有仓库 [`woshibaiwanli/safety-eval-assistant`](https://github.com/woshibaiwanli/safety-eval-assistant)（2026-12-29 创建并推送 `main`）；分支保护与 CI 从 M0 起逐步启用。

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
| GitHub | 账号 `woshibaiwanli`；本机 Git 凭据管理器已存 GitHub 凭据（HTTPS 可用）；无 `gh` CLI | 用 Git 命令行 + 已存凭据推送；自动化走 API |

## 现在需要你做的事

1. **M0 环境**：装好 Docker Desktop（WSL2 后端）并确认 `docker compose version` 可用；本机默认 `java` 是 1.8，项目统一用 `D:/Java/jdk21`（M0 会做环境检查脚本再验一遍）。
2. 其余 D2/D3/D7–D10/D12–D18 未回复项按默认方案执行（无 Key 用 Stub；不接外部系统；只支持文本型 PDF/DOCX；本地 Compose 部署等），有不同意见随时说。
3. **不要在聊天里发 API Key、GitHub Token 或真实内部标准全文**；真实 Key 只在 M3 前由你本人写进本机 `.env`。

## 许可

内部练习项目，暂未开放许可；公开仓库前需确认许可证与内容脱敏。
