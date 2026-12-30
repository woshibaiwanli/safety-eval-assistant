# ADR-0014：会话使用容器内存 `HttpSession`（Spring Security + CSRF），Spring Session JDBC 延后

- 状态：已接受
- 日期：2026-12-30
- 决策人：项目作者

## 背景
需要登录、CSRF 防护、会话失效（停用账号/改密后旧会话立即失效）；当前为单实例部署。

## 决策
使用 Spring Security 7 的容器内存会话 + Cookie（HttpOnly/SameSite）+ CSRF（`GET /api/auth/csrf` 预取，登录后 `changeSessionId` 并重取）；`session_epoch` 字段做即时失效；登录与改密接口同样校验 CSRF；重启后需重新登录。Spring Session JDBC 留作切换方案（只换会话存储，契约零改动，约 0.5 人日）。

## 理由
- 少两张表与一套配置；单机重启掉线成本可接受。

## 代价与风险
- 重启需重登、不可多实例。触发重新评估：要求会话重启不掉线，或多实例部署。

## 被否决的备选方案
- 一开始就用 Spring Session JDBC：多两张表 + 清理任务，当前收益低。
- JWT 无状态会话：无法即时吊销（需黑名单），与“停用账号旧会话立即失效”冲突。

## 影响范围
`auth` 模块、Security 配置、`session_epoch` 字段、前端 CSRF 生命周期处理。
