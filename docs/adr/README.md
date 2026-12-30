# 架构决策记录（ADR）

本目录保存对本项目有长期影响的决策，一条决策一个文件，命名 `ADR-000N-标题.md`。格式：状态（提议/已接受/已替代/已废弃）、日期、决策人、背景、决策、理由、代价与风险、被否决的备选方案、影响范围。

M0 已按规划 `docs/00-项目规划.md` 第 4 章的基线把 14 条决策落成正式 ADR：

| 编号 | 决策 |
|---|---|
| [ADR-0001](ADR-0001-模块化单体.md) | 模块化单体：单 Maven 模块 + 12 个业务包 + ArchUnit |
| [ADR-0002](ADR-0002-PostgreSQL统一存储.md) | PostgreSQL 16 + pgvector + pg_trgm 单库统一存储（业务 + 关键词 + 向量） |
| [ADR-0003](ADR-0003-MyBatis-Plus加手写SQL.md) | ~~MyBatis-Plus 单表 CRUD + 手写 SQL~~ → **已替代**：见 ADR-0015（`JdbcClient` + 手写 SQL） |
| [ADR-0004](ADR-0004-规则引擎算分.md) | 扣分与等级只由确定性规则引擎计算，LLM 不产出分值 |
| [ADR-0005](ADR-0005-人工复核门禁与三类信息分栏.md) | AI 产物默认草稿；人工确认才入台账；原文/规则/AI 推演分栏 |
| [ADR-0006](ADR-0006-本地文件卷与存储端口.md) | 本地文件卷 + `FileStorage` 端口 |
| [ADR-0007](ADR-0007-AI出站端口与适配器.md) | AI 出站走 `AiGateway` 端口 + Spring AI 适配器 + Stub |
| [ADR-0008](ADR-0008-批量任务用DB任务表.md) | 批量/解析/向量化任务用 DB 任务表 + 应用内有界线程池 |
| [ADR-0009](ADR-0009-不引Redis.md) | 不引入 Redis；Caffeine（可选）+ DB 响应缓存 |
| [ADR-0010](ADR-0010-单机DockerCompose.md) | 单机 Docker Compose 三容器；CI 只构建不自动部署 |
| [ADR-0011](ADR-0011-不做SSE流式.md) | v1 不做 SSE 流式；同步接口 + 异步任务轮询 |
| [ADR-0012](ADR-0012-向量空间按模型隔离.md) | 向量空间按 embedding 模型隔离；换模型重建索引 |
| [ADR-0013](ADR-0013-ProblemDetails与错误码.md) | Problem Details（RFC 9457）+ `SAE-*` 错误码，不做外层包装 |
| [ADR-0014](ADR-0014-内存会话与延后SpringSession.md) | 会话用容器内存 `HttpSession`；Spring Session JDBC 延后 |
| [ADR-0015](ADR-0015-持久层用JdbcClient手写SQL.md) | 持久层改用 Spring `JdbcClient` + 手写参数化 SQL（替代 ADR-0003） |

新增 ADR：复制以下模板，编号顺延，并在上表补一行；被替代的 ADR 把状态改为“已替代（被 ADR-000Y 替代）”，不删除原文。

```markdown
# ADR-000X：标题

- 状态：提议 / 已接受 / 已替代（被 ADR-000Y 替代）/ 已废弃
- 日期：YYYY-MM-DD
- 决策人：项目作者

## 背景
## 决策
## 理由
## 代价与风险
## 被否决的备选方案
## 影响范围
```
