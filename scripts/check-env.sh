#!/usr/bin/env sh
# 环境自检脚本（M0 交付物）：./scripts/check-env.sh
# 只做检查与提示，不安装任何东西、不修改系统配置。
# 退出码：0 必需项全部通过；1 存在必需项缺失。

set -u

ok=0
warn=0
fail=0

pass() { ok=$((ok + 1)); printf '  [OK]   %s\n' "$1"; }
warnp() { warn=$((warn + 1)); printf '  [WARN] %s\n' "$1"; }
failp() { fail=$((fail + 1)); printf '  [FAIL] %s\n' "$1"; }

echo "== safety-eval-assistant 环境检查 =="

# ---------- Git ----------
if command -v git >/dev/null 2>&1; then
  pass "git: $(git --version 2>/dev/null)"
  name=$(git config --get user.name 2>/dev/null || true)
  email=$(git config --get user.email 2>/dev/null || true)
  if [ "$name" = "woshibaiwanli" ]; then
    pass "git user.name = $name"
  else
    warnp "git user.name = '${name:-<空>}'（期望 woshibaiwanli）"
  fi
  case "$email" in
    *users.noreply.github.com) pass "git user.email = $email（noreply，可公开）" ;;
    "") warnp "git user.email 未配置" ;;
    *) warnp "git user.email = $email（非 noreply；若仓库公开建议改 noreply）" ;;
  esac
else
  failp "未找到 git"
fi

# ---------- JDK 21 ----------
# 依次尝试：JAVA_HOME、本机约定的 D:/Java/jdk21、PATH 里的 java；任一为 21 即通过。
JAVA21=""
JAVA_SEEN=""
for cand in "${JAVA_HOME:-}/bin/java" "D:/Java/jdk21/bin/java" "D:/Java/jdk21/bin/java.exe" "$(command -v java 2>/dev/null || true)"; do
  [ -n "$cand" ] || continue
  [ -x "$cand" ] || command -v "$cand" >/dev/null 2>&1 || continue
  jver=$("$cand" -version 2>&1 | head -1)
  JAVA_SEEN="${JAVA_SEEN}${jver} (${cand}); "
  case "$jver" in
    *\"21.*) JAVA21="$cand"; break ;;
  esac
done
if [ -n "$JAVA21" ]; then
  pass "JDK 21 可用：$JAVA21"
  if [ -n "${JAVA_HOME:-}" ] && [ "$JAVA_HOME/bin/java" != "$JAVA21" ] && [ "$JAVA_HOME/bin/java.exe" != "$JAVA21" ]; then
    warnp "当前 JAVA_HOME 指向 ${JAVA_HOME}（非 21）；跑后端前请临时设置：JAVA_HOME=$(dirname "$(dirname "$JAVA21")")"
  fi
else
  failp "未找到 JDK 21。已发现：${JAVA_SEEN:-无}。请安装 JDK 21 或设 JAVA_HOME=D:/Java/jdk21"
fi

# ---------- Maven ----------
if [ -x "./backend/mvnw" ] || [ -f "./backend/mvnw.cmd" ]; then
  pass "Maven Wrapper 存在：backend/mvnw(.cmd)（Maven 3.9.9，无需本机 Maven）"
else
  warnp "未找到 backend/mvnw；请在 backend/ 下运行 mvn wrapper:wrapper"
fi
if command -v mvn >/dev/null 2>&1; then
  pass "本机 mvn: $(mvn -v 2>/dev/null | head -1)"
else
  warnp "本机未安装 mvn（有 Wrapper 即可，非必需）"
fi

# ---------- Node / npm ----------
if command -v node >/dev/null 2>&1; then
  nver=$(node -v 2>/dev/null | sed 's/^v//')
  major=$(printf '%s' "$nver" | cut -d. -f1)
  if [ "${major:-0}" -ge 20 ]; then
    pass "node: v$nver"
  else
    failp "node 版本过低：v$nver（需要 ≥20，推荐 22）"
  fi
else
  failp "未找到 node（需要 ≥20，推荐 22）"
fi
if command -v npm >/dev/null 2>&1; then
  pass "npm: $(npm -v 2>/dev/null)"
else
  failp "未找到 npm"
fi

# ---------- Docker ----------
# Docker Desktop 按用户安装时默认不进入已有终端的 PATH，这里补几个常见位置（只读探测）。
DOCKER_BIN=""
for cand in "$(command -v docker 2>/dev/null || true)" \
            "${LOCALAPPDATA:-$HOME/AppData/Local}/Programs/DockerDesktop/resources/bin/docker.exe" \
            "/c/Program Files/Docker/Docker/resources/bin/docker.exe"; do
  [ -n "$cand" ] && [ -x "$cand" ] && { DOCKER_BIN="$cand"; break; }
done
if [ -n "$DOCKER_BIN" ]; then
  pass "docker: $("$DOCKER_BIN" --version 2>/dev/null | head -1)（$DOCKER_BIN）"
  if "$DOCKER_BIN" compose version >/dev/null 2>&1; then
    pass "docker compose: $("$DOCKER_BIN" compose version 2>/dev/null | head -1)"
  else
    warnp "docker compose 不可用"
  fi
  if "$DOCKER_BIN" info >/dev/null 2>&1; then
    pass "Docker 守护进程运行中：$("$DOCKER_BIN" info --format '{{.ServerVersion}} / {{.OSType}} / CPU {{.NCPU}} / 内存 {{.MemTotal}} 字节' 2>/dev/null)"
  else
    warnp "Docker 守护进程未运行：请从开始菜单手动启动 Docker Desktop，等托盘图标就绪后重跑本脚本"
  fi
else
  warnp "未找到 Docker Desktop：M1 的 Testcontainers 集成测试与 M6 的 Compose 部署需要它；M0 后端单元/切片测试不依赖 Docker"
fi

# ---------- 上游网络（仅提示） ----------
if curl -s -o /dev/null --max-time 10 https://repo.maven.apache.org/maven2/ 2>/dev/null; then
  pass "Maven Central 可达"
else
  warnp "Maven Central 不可达（可能需代理/镜像；Maven 本地仓库已有缓存时可离线构建）"
fi

echo
echo "小结：通过 $ok 项，提示 $warn 项，失败 $fail 项"
if [ "$fail" -gt 0 ]; then
  echo "结果：未通过（请先解决 FAIL 项）"
  exit 1
fi
echo "结果：通过（WARN 项不阻塞 M0；M1 开始前请确认 Docker 守护进程运行中）"
exit 0
