# ADR-0013：统一使用 Problem Details（RFC 9457）+ 错误码命名空间，不做 `{code,msg,data}` 外层包装

- 状态：已接受
- 日期：2026-12-30
- 决策人：项目作者

## 背景
前后端需要统一的错误结构，便于前端按错误码分支、日志与审计按 traceId 串联。

## 决策
成功 = HTTP 2xx + 资源体；列表 = `{items, page, total, pageSize}`；失败 = HTTP 4xx/5xx + `application/problem+json`，扩展 `code`、`traceId`、`fieldErrors[]`；错误码 `SAE-<DOMAIN>-<4位>`（1xxx 入参 / 2xxx 业务态 / 3xxx 权限与安全 / 4xxx 外部与资源 / 5xxx 系统）；不做 `{code,msg,data}` 包装。详见 `docs/05-错误码约定.md`。

## 理由
- HTTP 语义清晰；前端按 `code` 分支而不是猜字符串；日志/审计可直接用 traceId。

## 代价与风险
- 需要手写 `@ControllerAdvice` 与前端拦截器（一次性成本）；错误码目录需维护（M0 起冻结，改动需评审）。

## 被否决的备选方案
- 所有接口 200 + `{code,msg,data}`：把 HTTP 语义抹平，监控与缓存/重试策略难做。
- 仅用 HTTP 状态不带业务码：前端无法精确区分同一状态下的不同业务原因。

## 影响范围
`common` 错误模型、所有 Controller、前端 `http` 封装、OpenAPI 快照。
