# Docker Desktop 常用界面中英对照（4.103，Windows）

> 说明：Docker Desktop 官方只提供英文界面，设置里没有语言切换项（安装包 `frontend/locales` 只有 `en-US.pak`，界面资源中没有中文）。本项目**不使用第三方汉化包**（替换 `app.asar` 属非官方改包，版本不匹配会闪退、升级失效、无法验证是否安全）。本页把会用到的界面词做成对照；日常容器操作直接用命令完成，不必点界面。

## 启动 / 退出 / 状态

| 英文界面 | 含义 |
|---|---|
| 开始菜单 → Docker Desktop | 启动（首次进入会显示引导/登录页，登录用你的 Docker 账号；不登录也可稍后使用） |
| 托盘鲸鱼图标 → Dashboard | 打开主界面 |
| 托盘鲸鱼图标 → Quit Docker Desktop | 完全退出 |
| 右下角 Engine running / Engine stopped | 引擎运行中 / 已停止 |
| Settings → General → Start Docker Desktop when you sign in | 开机自启开关 |
| 出错弹窗里的 **Quit** / **Reset to factory defaults** | 退出 / 重置为出厂（后者会清掉镜像与容器数据，非必要不要点） |

## 左侧导航

| 英文 | 中文 | 本项目会用到的场景 |
|---|---|---|
| Containers | 容器 | 查看 `postgres` / `backend` / `nginx` 是否在跑、看日志（Logs）、进入终端（Exec） |
| Images | 镜像 | 查看已拉取的 `pgvector/pgvector:pg16`、`eclipse-temurin:21-jre`、`nginx:alpine` |
| Volumes | 数据卷 | 数据库与上传文件卷；**不要随手删除**，删了等于清库 |
| Builds | 构建记录 | 构建 `backend/frontend` 镜像时看进度与缓存 |
| Docker Scout | 镜像漏洞扫描 | 可选，免费功能；忽略不影响项目 |
| Extensions | 扩展 | 本项目不装扩展 |
| Learning center | 教程 | 不需要 |

## Settings（右上角齿轮）

| 英文 | 中文 | 说明 |
|---|---|---|
| General | 通用 | 外观主题、开机自启、Shell 补全等；默认即可 |
| Resources → Advanced | 资源 → 高级 | CPU / 内存上限（Compose 规划按 2 vCPU / 4GB 设计，具体按你机器调整） |
| Resources → Disk image location | 虚拟磁盘位置 | 默认在 C 盘，占空间大时可迁移 |
| Docker Engine | 引擎配置 | `daemon.json` 的图形编辑（镜像加速等）；改错会起不来，改动注意 JSON 格式 |
| Docker Compose | Compose 设置 | 一般不用改 |
| Builders | 构建器 | 默认 `default` 构建器即可 |
| Kubernetes | K8s | **保持关闭**，本项目不用 |
| Software updates | 软件更新 | 保持默认；升级后本页仍适用 |
| Extensions | 扩展 | 保持默认关闭 |
| Features in development / Beta features | 实验功能 | 不要开启 |
| Docker Offload / AI | 云端卸载 / AI | 需要登录与订阅，**不要开启** |
| Apply & restart | 应用并重启 | 改完资源等设置后点它 |

## 本项目常用命令（比点界面快）

```bash
# 启动数据库容器（Compose 文件在 M6 前只起 postgres 也行）
docker compose up -d postgres

# 看容器状态 / 日志 / 进入 psql
docker compose ps
docker compose logs -f postgres
docker compose exec postgres psql -U sae -d sae

# 停止并保留数据；删除容器但不动数据卷
docker compose stop
docker compose down
```

> 提示：本机的 `docker` 命令在 `%LOCALAPPDATA%\Programs\DockerDesktop\resources\bin\`，新开的终端会自动带进 PATH；旧终端里找不到时重开一个终端，或运行 `sh scripts/check-env.sh` 看它自动探测到的路径。
