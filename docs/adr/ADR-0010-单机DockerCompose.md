# ADR-0010：初始部署为单机 Docker Compose 三容器（postgres / backend / nginx），CI 只构建不自动部署

- 状态：已接受
- 日期：2026-12-30
- 决策人：项目作者

## 背景
项目按“可上线标准”练手，但不投入真实业务；需要一个可复现、可回滚、成本低的部署方式。

## 决策
`deploy/` 提供 Docker Compose：`postgres`（`pgvector/pgvector:pg16`，端口不对外）、`backend`（应用镜像，含 JDK 21 运行时）、`nginx`（静态前端 + 反向代理 `/api`，`client_max_body_size 25m`，不反代 `/actuator` 与 swagger）；数据库与上传卷用命名卷；镜像 tag 使用 git sha；GitHub Actions 在 tag 时构建并推送 ghcr.io，不自动部署；发布由 `deploy/release.sh` 手动执行，回滚切回上一个镜像 tag；数据库迁移 forward-only + expand-contract。

## 理由
- 可复现、可回滚、成本最低；单人可维护。

## 代价与风险
- 无 HA、无集中监控/告警；RPO ≤24h（每日 `pg_dump` + 上传卷打包，保留 7 份 + 异机副本）、RTO ≤1h。触发：需要高可用或 SLA 时再评估。

## 被否决的备选方案
- Kubernetes：学习与运维成本远超项目收益。
- 直接上传 jar 到云主机：环境不可复现，回滚靠手工。

## 影响范围
`deploy/`、`.github/workflows`、运维手册、备份恢复演练脚本。
