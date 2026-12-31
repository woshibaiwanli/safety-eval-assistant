# 后端镜像（M7 容器化）：多阶段构建 —— Maven 编译打包 → JRE 运行
# 用法（单机构建验证）：docker build -f backend/Dockerfile ./backend
# 正式部署走 compose：docker compose up -d --build

# ---- 构建阶段：maven 3.9 + JDK 21（与项目 Java 21 基线一致） ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# 先只拷 pom 单独解析依赖：源码不变时该层命中缓存，重复构建显著加速
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline -DskipTests || true

# 再拷源码打包（跳过测试：测试已在本地 ./mvnw verify 与 CI 覆盖）
COPY src ./src
RUN mvn -B -DskipTests package

# ---- 运行阶段：仅 JRE，缩小镜像体积与攻击面 ----
FROM eclipse-temurin:21-jre
WORKDIR /app

# 非 root 用户运行（uid/gid 固定，避免与宿主机常用 uid 冲突）
RUN groupadd --system --gid 1001 sae \
 && useradd --system --uid 1001 --gid sae --create-home sae

# 容器内存感知：堆上限 = 容器内存的 75%，避免 JVM 超出 cgroup 限额被 OOM Kill
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

# 上传/导出文件持久化目录：compose 挂具名卷 sae-files 到 /app/files（见 compose.yaml）
RUN mkdir -p /app/files && chown -R sae:sae /app/files
ENV SAE_FILE_STORAGE_ROOT=/app/files

# 只拷运行产物（jar），不带入构建缓存与源码
COPY --from=build --chown=sae:sae /build/target/sae-backend-*.jar app.jar

USER sae

# 健康检查：就绪探针（/actuator/health/readiness 已在 SecurityConfig permitAll，无需登录）
# start-period 60s：给 Flyway 建表与首次启动管理员初始化留时间
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
  CMD wget -qO- http://localhost:8080/actuator/health/readiness || exit 1

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
