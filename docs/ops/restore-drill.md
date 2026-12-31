# 备份与恢复演练（M7 · v1.0.0）

> 对应验收：`docs/04` §9 AC-14（TC-OPS-001：备份 → 删库 → 恢复 → 校验一致；RPO ≤24h、RTO ≤1h）。
> 本文步骤在部署运行手册（[部署运行手册.md](部署运行手册.md)）的单机 Compose 拓扑上执行。

## 1. 备份（建议每日一次，RPO ≤24h）

```bash
# 1) 数据库逻辑备份（-Fc 自定义压缩格式）
docker exec sae-postgres pg_dump -Fc -U sae sae > backup/$(date +%Y%m%d)-sae.dump

# 2) 文件存储目录备份（上传原件/导出件，具名卷 sae-files 挂在 backend 容器 /app/files）
docker exec sae-backend tar czf - /app/files > backup/$(date +%Y%m%d)-files.tar.gz

# 3) 将 backup/ 目录同步到外部存储（移动硬盘/网盘/另一台机器）——备份必须离开本机
```

注意：`pg_dump` 用户名/库名与 `.env`（`SAE_DB_USERNAME`/`SAE_DB_NAME`，默认 `sae`/`sae`）一致；备份文件含全部业务数据，按内部敏感数据保管。

## 2. 恢复演练（TC-OPS-001，建议每季度或发版前执行一次）

演练原则：**新卷起库 → 导入 → 恢复文件 → 启动验证**，全程不动生产卷 `sae-pgdata`。

```bash
# 1) 停止应用（避免写入）
docker compose stop backend frontend

# 2) 生成演练专用空库容器（新卷，不复用 sae-pgdata；容器名/端口错开）
docker run -d --name sae-drill-pg \
  -e POSTGRES_DB=sae -e POSTGRES_USER=sae -e POSTGRES_PASSWORD=sae \
  -e TZ=Asia/Shanghai -p 127.0.0.1:55432:5432 \
  -v sae-drill-pgdata:/var/lib/postgresql/data \
  pgvector/pgvector:pg16
docker exec sae-drill-pg pg_isready -U sae -d sae   # 等待就绪

# 3) 导入数据库备份
cat backup/20260101-sae.dump | docker exec -i sae-drill-pg pg_restore -U sae -d sae --no-owner

# 4) 恢复文件存储（解包到新卷；先起一个临时挂载容器）
docker volume create sae-drill-files
docker run --rm -v sae-drill-files:/restore -v "$PWD/backup:/backup" alpine \
  sh -c "cd /restore && tar xzf /backup/20260101-files.tar.gz --strip-components=2"

# 5) 用演练卷起应用（临时覆盖 compose 卷；或起一个临时 backend 指向 55432）
docker compose up -d --build
# 演练完成后用 docker compose down 清理，再按原配置恢复正式卷

# 6) 清理演练资源
docker rm -f sae-drill-pg && docker volume rm sae-drill-pgdata sae-drill-files
```

## 3. 恢复后验证清单（逐项勾选）

| # | 验证点 | 通过标准 |
|---|---|---|
| 1 | 登录 | 管理员/评估员账号可登录（密码沿用备份时点） |
| 2 | 台账条数与合计 | 「复核台账」条数、扣分合计与备份前一致（含“已作废 N 条不计分”口径） |
| 3 | 审计记录 | 最近的登录/变更审计（`/api/audit-events`，ADMIN）与备份前一致 |
| 4 | AI 调用记录 | `/api/ai/calls` 留痕完整（用途/模型/token），不含任何密钥字段 |
| 5 | 上传原件 | 「知识库」打开标准文档、条款锚点/引文正常；文件下载可打开（上传原件从 sae-files 恢复成功） |
| 6 | 导出件 | 台账 xlsx / 整改 docx 重新导出成功（旧导出件按 TTL 已过期则跳过） |
| 7 | 任务状态 | `/api/jobs` 无永久 RUNNING 悬挂任务（恢复后 worker 自动回收租约过期任务） |
| 8 | 向量索引 | 「知识库 → 索引管理」（ADMIN）中索引计数完整；如 `kb_chunk_embedding` 随库恢复则无需重建，否则在弹窗点「重建全部索引」或 `POST /api/retrieval/index {all:true}` 重建 |
| 9 | RPO/RTO | 记录备份时间点 → 恢复完成时刻：数据缺失 ≤24h、全程 ≤1h |

## 4. 演练记录（主理人合并后真实执行一次并回填）

| 日期 | 操作人 | 备份时点 | RPO | RTO | 结果 | 遗留问题 |
|---|---|---|---|---|---|---|
| （待回填） | | | | | | |
