# ADR-0008：批量/解析/向量化任务采用数据库任务表 + 应用内有界线程池

- 状态：已接受
- 日期：2026-12-30
- 决策人：项目作者

## 背景
需要异步执行上传解析、向量化、批量整改等长耗时任务，并能查进度、重试失败项、取消、重启后恢复；不想引入消息队列或独立 worker 服务。

## 决策
`job` / `job_item` 两张表 + 有界线程池（core 2 / max 4 / queue 64）；`FOR UPDATE SKIP LOCKED` 领取；租约 60s + 心跳 15s；单行重试 ≤3（指数退避）；任务态 6 值 `PENDING / RUNNING / SUCCEEDED / PARTIAL / FAILED / CANCELLED`（取消为 `cancel_requested` 软标志由 worker 优雅收敛）；启动时回收过期租约；各业务模块实现 `JobHandler` SPI，`batch` 不认识任何业务模块。

## 理由
- 零新基础设施；进度与失败明细可直接 SQL 查询并在前端轮询；重启可恢复。

## 代价与风险
- 自研状态机/租约/幂等约 1–2 人日；单进程吞吐有限（演示规模够用）。

## 被否决的备选方案
- RabbitMQ/Kafka + 独立 worker：多组件、多部署单元，单人维护成本高。
- `@Async` + 内存队列：重启丢任务、无法查询进度与重试。

## 影响范围
`batch` 模块、`job/job_item` 表、kb/remediation/issue 的 JobHandler 实现、任务页轮询。
