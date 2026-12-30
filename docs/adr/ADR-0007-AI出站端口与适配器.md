# ADR-0007：AI 出站走自建 `AiGateway` 端口 + Spring AI 适配器 + Stub

- 状态：已接受
- 日期：2026-12-30
- 决策人：项目作者

## 背景
模型供应商、模型名与接口字段会变化；CI 与本地测试不能依赖真实 Key；需要统一审计（`ai_call_log`）与降级语义。

## 决策
定义 `AiGateway`（`chat(TextRequest)` + `embed(EmbedRequest)`），7 个 AI 用途按 `purpose` 分派；实现放在 `ai.infra`：`StubAiGateway`（确定性夹具）+ OpenAI 兼容适配器（Spring AI 2.1.1，`AI_BASE_URL` 可指向任意兼容端点或 WireMock）；统一 13 字段响应信封与 8 个 `degradeReason`；CI 一律 `SAE_AI_MODE=STUB`；M0 探针确认 `spring-ai-starter-model-openai` 2.1.1 在 Boot 4.2.1 下可装配（STUB 模式通过 `spring.ai.model.*=none` 关闭模型自动装配，真实调用由适配器接管）。

## 理由
- 供应商可替换；CI 无 Key 也能跑管线测试；出站调用只出现在 `ai.infra`（ArchUnit 规则 ⑥）。

## 代价与风险
- 薄适配层约 1 人日；Spring AI 2.x API 演进需跟进。触发：Spring AI 不兼容时退回手写 `RestClient`，端口与信封不变。

## 被否决的备选方案
- 业务代码直接调供应商 SDK：替换成本高、审计分散、无法在 CI 里跑。
- 自研多 Agent 框架：超出 v1 需要，复杂且不可控。

## 影响范围
`ai` 模块、`ai_call_log`、所有 AI 用途的降级与前端提示、评测脚本。
