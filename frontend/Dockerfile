# 前端镜像（M7 容器化）：多阶段构建 —— Node 编译 → Nginx 托管静态资源
# 正式部署走 compose：docker compose up -d --build

# ---- 构建阶段：Node 22（与本地开发版本一致） ----
FROM node:22-alpine AS build
WORKDIR /build

# 先拷 package*.json 单独 npm ci：源码不变时命中缓存
COPY package.json package-lock.json ./
RUN npm ci

# 再拷源码执行生产构建（输出 dist/，见 vite.config.ts outDir）
COPY . .
RUN npm run build

# ---- 运行阶段：Nginx 托管 dist + /api 反代（见 nginx.conf） ----
FROM nginx:1.27-alpine

# 只替换 server 块配置（不覆盖 nginx.conf 主文件，保留官方基础配置）
COPY nginx.conf /etc/nginx/conf.d/default.conf

COPY --from=build /build/dist /usr/share/nginx/html

EXPOSE 80
# Nginx 官方镜像自带 /etc/nginx/conf.d/default.conf 的健康检查可按需用
# curl -f http://localhost/；此处不额外加 HEALTHCHECK（端口即探活，backend 已有）
