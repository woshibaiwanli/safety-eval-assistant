# 变更记录（CHANGELOG）

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)；版本对应里程碑标签（`v0.0.1-m0`、`v0.1.0-m1` … `v1.0.0`）。

## [Unreleased]

## [1.2.0] - 2026-12-31

> M9 清理重复能力 + 生产化收口：以 Agent 为统一对话入口；完整删除/合并/保留/影响范围清单见 `docs/13-M9清理与生产化记录.md`。

### 删除（与 Agent 重叠或仅服务旧流程）

- **前端页面**：`views/MatchView.vue`（标准匹配）、`views/InterpretView.vue`（条款解读）、`views/RetrievalTestView.vue`（检索测试台）、`views/WorkbenchView.vue`（M1 占位工作台）；`components/match/` 整目录（`CandidateCard`、`FeedbackDialog`、`InsufficientPanel`、`ResultBanners`、`SearchFilterPanel`）。
- **前端死代码**：`api/interpret.ts`+spec、`utils/interpret.ts`+spec、`types/interpret.ts`、`utils/retrieval.ts`+spec（`formatEffectStatus`/`effectStatusTagType` 迁入 `utils/kb.ts`）、`types/retrieval.ts`（`IndexStatus`/`IndexRequestPayload` 迁入 `types/kb.ts`）；`api/retrieval.ts` 精简为 `getRetrievalStatus` + `requestIndex`。
- **后端接口**：`POST /api/interpret/notes`、`GET /api/interpret/notes`、`GET /api/interpret/notes/{noteId}`（解读笔记）；`POST /api/retrieval/feedback`、`GET /api/retrieval/feedback`；`POST /api/retrieval/test`。
- **后端代码**：`NoteAppService`、`InterpretNoteRepository`、`NoteCreateRequest`、`NoteCreatedDto`、`NoteDto`、`FeedbackAppService`、`RetrievalFeedbackRepository`、`FeedbackRequest`、`FeedbackDto`、`FeedbackCreatedDto`、`RawScore`、`RetrievalAppService.testSearch`、`SearchResponse.rawScores`；`AuditActions` 移除 `RETRIEVAL_FEEDBACK_CREATED`、`INTERPRET_NOTE_CREATED`；`MetaController` 字典移除 `feedbackReasons`、`purposes` 移除失效 `EMBED` 并补 `AGENT_CHAT`；`ErrorCode.RET_2001` 文案改为「项目或标准版本不存在」。
- **测试**：`RetrievalFeedbackIT`（3 用例）、`InterpretIT.notesCreateListFilterAndAudit`、`RetrievalIT.adminTestEndpointReturnsRawScoresAndTiming`；`RetrievalEvalIT` 报告模板去掉 `/test`+`rawScores` 指引。

### 新增 / 变更

- **统一入口（前端）**：登录后默认进入 `/agent`「智能助手」；`AgentView.vue` 升级为工作台首页——时段问候+显示名+日期、4 张真实 KPI 卡（台账已确认/扣分合计、待人工核定、证据待补、待办问题单；来自 `getLedgerStats` 与 `listIssues`，骨架加载、失败 `—` 可重试）、快捷业务模块卡片（问题单/复核台账/批量整改/知识库/项目 + ADMIN 的规则库、系统管理）、示例问题、复核声明；不自动选中历史会话，支持 `?sessionId=` 与 `?q=`；对话气泡/卡片化输入区视觉升级。
- **路由重定向**：`''`、`/workbench`、`/match`、`/interpret` → `/agent`；`/kb/retrieval-test` → `/kb`（放在 `kb/:docId` 之前）；无失效入口。
- **索引管理**：新增 `components/kb/IndexManageDialog.vue`，知识库页 PageHeader 增加 ADMIN「索引管理」按钮：展示 AI 模式/模型/文档·版本·条款·切片/索引覆盖进度/术语数；「重建全部索引」→ `POST /api/retrieval/index {all:true}` + `useJobPolling` 轮询 + 终态刷新状态。
- **系统管理 `/admin`（ADMIN，新增）**：`views/SystemAdminView.vue` + `api/system.ts` + `types/system.ts` + `utils/system.ts`：用户管理（筛选/分页/新建/编辑/启停（不可停用自己）/重置密码（密码策略实时校验））、AI 调用记录（purpose/status 筛选/详情含请求·响应摘录、tokens、耗时、错误码、traceId）、审计日志（类别/事件类型/对象类型/日期范围筛选/详情 JSON）；接入路由（`roles: ['ADMIN']`）与菜单。
- **视觉刷新**：`tokens.css` 新增阴影/圆角/surface/focus-ring 与现代 Element Plus 覆盖（保留既有 `--sa-*` 变量名）；`AppLayout.vue` sticky 顶栏 + 盾形品牌标 + 图标胶囊导航 + 用户首字母头像 + 离线模式细条；`LoginView.vue` 双栏视觉与生产文案；`PageHeader.vue` 排版优化。
- **文案清理**：删除 M1 占位工作台与开发期文案；`DeactivateDialog` 停用说明改为真实口径；STUB 提示统一为「当前为离线演示模式（STUB）：AI 结果为规则模拟，不调用真实模型」；`IssueDetailView`/`IssueWorkbenchView` 去掉对已删「标准匹配」的引用。
- **Agent 提示词增强**：`resources/agent/react-system.md` 的最终答复要求改为结构化呈现（检索列条款号/标准号/原文摘录；解读按「要求点/核查清单（资料·现场·人员）/高频问题/关联评分规则」分点；规则列编码/等级/计分；台账给数字；不复述完整 JSON；≤600 字；必须以「AI 生成，需评估员复核」结尾）；`StubAgentChatPolicy` 未改。
- **文档**：新增 `docs/13-M9清理与生产化记录.md`；更新 `README.md`、`docs/00-项目规划.md`、`docs/12-Agent架构与使用指南.md`、`docs/05-错误码约定.md`、`docs/eval/README.md`、`docs/ops/部署运行手册.md`、`docs/ops/restore-drill.md`；重生成 `docs/api/openapi.json`（paths 82 / operations 99）。
- **验证**：后端 **578 测试全绿**（Surefire 390 + Failsafe 188）；前端 **214 单测**（21 文件）+ lint/typecheck/build 全绿；真实模型真机冒烟 **30 项全过**（旧端点 404、保留接口正常、Agent 检索+规则/规则查询/结构化解读/台账统计、`/admin` 数据源）。

### 兼容性与影响

- 旧接口直接返回 404，无兼容期；前端旧路由全部重定向；`/api/meta/dictionaries` 的 `feedbackReasons` 与 `purposes.EMBED` 移除、新增 `purposes.AGENT_CHAT`。
- 无数据库迁移变更；`retrieval_feedback`、`interpret_note` 表与历史数据保留（无读写路径）；无 npm 依赖变化。

## [1.1.0] - 2026-12-31

### 新增（Agent 化改造）

- **统一模型配置（`ai` 模块）**：`sae.ai.chat-profile` + `sae.ai.profiles` 命名模型档案（`ModelProfile(baseUrl, apiKey, chatModel, embeddingModel)`），默认档案来自 `.env` 原四项（向后兼容）；`AiProperties.resolveProfile()`：未知档案名启动失败（中文原因）、档案字段空串回落扁平配置、`partial` 标记缺项；`AiConfig` 启动打印配置摘要（host + key 是否已配置，绝不打印 Key），REAL 缺项 WARN 列出缺项；`OpenAiCompatibleAiProvider` 全部改读解析后的档案。
- **Agent 对话网关（`ai` 模块）**：`AiGateway.agentChat(AgentChatCommand)`（`ChatTurn` 多轮消息 + `AgentChatResult`），不缓存、走预算护栏、最后一条 user 消息注入扫描、成功/失败均写 `ai_call_log`（purpose=`AGENT_CHAT`、prompt_key=`agent-react`、prompt_version=`agent-react@v1`、ref_type/ref_id 取命令）；REAL 走 OpenAI 兼容 `response_format=json_object`；STUB 走 `StubAgentChatPolicy`（确定性 ReAct 决策：按关键词选择 `kb_search`/`clause_interpret`/`rule_lookup`/`ledger_stats`，观察阶段拼装基于真实观察的中文答复，不编造）。
- **`agent` 模块（M8 主体）**：`domain`（`AgentRunState`/`ReActAction`/`ReActDecision`/`ToolParameter`/`AgentTool`/`AgentStateMachine`）；`app`（`ReActPromptBuilder`、`ReActConversationAssembler`、`ReActDecisionCodec` 修复重试、`ToolArgumentValidator`、`ToolRegistry`、`ToolInvoker`（独立线程池 + 超时 + 异常收敛）、`AgentLoop`（ReAct 循环/状态机/取消/forceFinal/审计）、`AgentRunExecutor`（有界线程池 + SecurityContext 跨线程复制 + 启动恢复）、`AgentChatAppService`、`AgentQueryAppService`）；`tools`（4 个真实工具：`kb_search`→`RetrievalPort`、`clause_interpret`→`InterpretPort`、`rule_lookup`→`RuleQueryPort`、`ledger_stats`→`LedgerStatsPort`，`ToolResultBudget` 控制结果体积）；`infra`（`AgentProperties`、四个 JdbcClient 仓储、`ThreadPoolTaskExecutor`）；`api`（`/api/agent/tools`、`/api/agent/sessions`（POST/GET/详情）、`/api/agent/chat`（202）、`/api/agent/runs/{runId}`、`/api/agent/runs/{runId}/cancel`）；提示词 `resources/agent/react-system.md`。
- **持久化（`V17__agent.sql`）**：`agent_session`/`agent_message`（会话记忆）/`agent_run`（6 态 + final_answer + error_code + tokens + cancel_requested）/`agent_step`（thought/动作/工具/参数 JSON/结果 JSON/成功/耗时/错误）；`ai_call_log.purpose` CHECK 增加 `AGENT_CHAT`；`AiPurpose.AGENT_CHAT`。
- **跨模块只读端口**：`retrieval.api.RetrievalPort`（+Impl）、`interpret.api.InterpretPort`（+Impl）、`ledger.api.LedgerStatsPort`（+Impl）；agent 只依赖各模块 `api`（ArchUnit 白名单）。
- **错误码与审计**：`SAE-AGENT-1001/2001/2002/4001/4003/4004/5000`；`AuditActions.AGENT_RUN_FINISHED`（终态写审计，含 state/stepCount/totalTokens/errorCode）；`/api/meta/dictionaries` 不变。
- **配置**：`sae.agent.*`（max-steps=6、history-message-limit=8、worker-pool-size=2、queue-capacity=32、tool-timeout-ms=20000、max-input-length=2000、max-output-tokens=1200）；`.env.example` 增加 `SAE_AI_CHAT_PROFILE` 说明。
- **前端**：`/agent` 智能助手页（`AgentView.vue` + `components/agent/AgentRunSteps.vue` + `api/agent.ts`/`types/agent.ts`/`utils/agent.ts`）：会话列表与新建、消息流、每条答复下方可折叠 ReAct 步骤（thought/工具中文名/参数与观察 JSON/成功失败/耗时）、执行中状态条与取消、失败态 errorCode/errorMessage/重试、可用工具弹窗、项目下拉、示例问题、Ctrl+Enter 发送；菜单「智能助手」。
- **验证脚本与文档**：`scripts/agent-smoke.mjs`（对运行中后端端到端冒烟 33 项，凭据走环境变量，REAL 限流退避重试）；`docs/12-Agent架构与使用指南.md`（目录与入口、模块职责、模型切换、ReAct 流程、工具清单与新增工具步骤、数据表、API、配置、排障、真实模型实测记录）；README/CHANGELOG/docs/00 更新；OpenAPI 快照重生成（+6 path / +7 操作）。
- **测试**：后端 **583 全绿**（Surefire 390 + Failsafe 193）：新增 `AiProfilesTest`(14)、`AiStubAgentChatPolicyTest`(30)、`AgentChatGatewayIT`(4)、`AiProviderAdapterTest` +5；agent 单测 71（`AgentStateMachineTest` 6、`ReActDecisionCodecTest` 12、`ToolArgumentValidatorTest` 10、`ReActConversationAssemblerTest` 8、`ToolInvokerTest` 12、`ReActPromptBuilderTest` 5、`ToolRegistryTest` 5、`AgentLoopTest` 13）；集成 `AgentIT`(8)、`AgentMaxStepsIT`(1)、`AgentDegradeIT`(1)；ArchUnit 21 条（新增 agent 模块依赖白名单，common 不得依赖 agent）。前端 **239 单测**（22 文件，新增 `utils/agent.spec.ts` 13、`api/agent.spec.ts` 11）。
- **真实模型真机验收（2026-12-31，通义系 MaaS `qwen-flash-2025-07-28` + `qwen3.7-text-embedding-flash`）**：`scripts/agent-smoke.mjs` **33 项全过**——4 工具目录、灭火器问题 ReAct（模型自主 `kb_search → rule_lookup → clause_interpret(参数错误被工具拒绝后纠错) → final`，约 7s/8.3k tokens，答复引用 `SYN-LXFD-04-001` 与 `R-FIRE-001` 并带“AI 生成，需评估员复核”）、同会话追问（记忆生效）、解读路径（`kb_search → clause_interpret`）、台账统计（扣分合计 0）、库外问题如实说无依据、终态取消 409、`ai_call_log` 有 20 条 `AGENT_CHAT` 记录且不泄露密钥；期间捕获一次上游 429 限流，运行按设计失败为 `SAE-AI-4002` 并退避重试成功（异常兜底实证）。

## [1.0.0] - 2026-12-31

> M7 质量加固、部署与验收发布——**v1.0.0 全部里程碑（M0–M7）交付完成**。

### 新增

- **容器化一键部署**：`backend/Dockerfile`（多阶段 maven:3.9-eclipse-temurin-21 构建 → eclipse-temurin:21-jre 运行；非 root 用户；`JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75`；HEALTHCHECK 打 `/actuator/health/readiness`）；`frontend/Dockerfile`（node:22-alpine 构建生产包 → nginx:1.27-alpine）；`frontend/nginx.conf`（`/api/` 反代 `backend:8080` 带 `X-Forwarded-*`、SPA fallback、gzip、静态资源 immutable 缓存、nosniff/X-Frame-Options DENY/Referrer-Policy；**不**反代 `/actuator` 与 swagger）；`compose.yaml` 新增 `backend`/`frontend` 服务与 `sae-files` 文件卷（postgres 与 `sae-pgdata` 兼容不变；backend 默认不对宿主机暴露端口）。
- **actuator 加固**：`application.yml` 暴露收窄为 `health,info,metrics`；探针组 readiness（`readinessState,db,diskSpace`）/ liveness（`livenessState`）。
- **部署文档**：`docs/ops/部署运行手册.md`（前置/一键部署/初始化/升级/日志排错/停止与数据保留）；`docs/ops/restore-drill.md`（备份与恢复演练步骤 + 验证清单 + 演练记录回填表）；`docs/11-M7验收记录.md`（AC-14…AC-17 映射与 UAT 走查清单骨架，主理人回填实测）；README 新增「Docker 一键部署」小节。
- **加固复核**（结论见 `docs/11-M7验收记录.md` §4）：日志脱敏（无密码/Key/Cookie 落日志）、Nginx 安全响应头、RFC 5987 导出文件名、文件卷持久化、Flyway 容器自动迁移。

### 验证（2026-12-31 主理人实测回填）

- **全新环境部署冒烟**：独立 compose 项目三容器（postgres/backend/frontend）从零构建启动 → Flyway V1–V16 自动执行 → 初始管理员创建 + 首登强制改密 → 演示导入 44 条款 → **完整业务闭环 42 项冒烟全过**（检索/解读/问题单/扣分/台账/整改/docx 导出，脚本 `.workbuddy/tmp/m7-smoke.mjs`）；镜像 backend 790MB（多阶段 8m28s）/frontend 76MB（37s）；`docker compose config` 合法；`docker compose down -v` 拆除后开发库不受影响。
- `./mvnw -B verify` 全绿（Failsafe 179 无回归）；`docs/11-M7验收记录.md` AC-14…AC-17 全部回填（AC-17 的“检索测试页保存回归集”P1 项让步，停 postgres 健康降级与磁盘水位演练列入下次）。

## [0.6.0-m6] - 2026-12-31

### 新增

- **F4-2 批量整改**：`file` 模块新增 `FileKind.REMEDIATION_BATCH`（xlsx/docx 白名单、ZIP 魔数、20MB、登录用户可传；`V16` 迁移扩展 kind CHECK）；`GET /api/remediations/batch/template`（xlsx 模板）、`POST /api/remediations/batch/preview`（同步解析+逐行校验+预计调用数+当日额度预检）、`POST /api/remediations/batch`（`Idempotency-Key` 必填、ERROR 行拦截 `REM-1003`、单用户并发 ≥2 拦截 `REM-1004`、预算超限 `AI-4004` → 202 任务）；`RemediationBatchJobHandler`（每行短事务、AI 调用在事务外、行失败不中断、SKIP 已有方案、部分成功 `PARTIAL`（`JobContext.markPartial()`）、取消在行边界收敛、幂等重跑不重复生成）；**通用行级重试** `POST /api/jobs/{jobId}/items/{itemId}/retry` 与批量 `POST /api/jobs/{jobId}/items/retry {onlyFailed:true}`（attempt 上限 `JOB-2004`、状态冲突 409 `JOB-2003`，重试后只处理未成功行）；错误报告/结果导出 xlsx（`remediation.domain.CellSanitizer` 公式注入防护）；`BatchFileParser`（xlsx 表头宽松匹配/超 200 行 `REM-1002`/空文件 `REM-1001`；docx“问题单ID：…”约定段落解析，无有效段落引导改用 Excel）；错误码 `REM_1002/1003/1004/1005/2006`、`JOB_2004`；审计 `REMEDIATION_BATCH_SUBMITTED`。
- **前端**：`/remediations/batch` 批量整改页（拖拽上传 → 自动预览（行状态徽标/统计条/告警）→ 提交（自动幂等键）→ 进度轮询（复用 useJobPolling）→ 取消/仅重传错误行/错误报告与结果导出下载）；菜单「批量整改」。
- 测试：`BatchFileParserTest`、`RemediationRowValidatorTest`、`RemediationBatchIT`（6 用例：预览 3OK/2ERROR → 提交 PARTIAL → 同幂等键同任务 → 错误报告/结果导出 → 修正重传不重复生成 → 行级重试 → 并发与权限）；`BatchJobIT` 的“未注册处理器”用例改为已注册 handler 的永久失败路径（`ScriptedJobHandler` permanent）；ArchUnit 21 条（remediation 白名单 + file.api/batch.api）。
- 验证：后端 **447 测试全绿**（268+179）；前端 **215 单测**全绿；OpenAPI 快照更新。

### 裁决

1. spec 中“5 行含 2 ERROR 提交 → PARTIAL”与“ERROR 行 → 400”矛盾，实现按后者（提交拦截），PARTIAL 用测试注入行级 AI 失败构造。
2. `job_item` 无 payload 列且契约不新增表/列：行载荷与结果存 `job_item.result` jsonb（ref_type=ISSUE、ref_id=问题单ID）。
3. 行级重试把 job 置回 PENDING（worker 领取时 attempt+1 回 RUNNING），语义与 spec“回 RUNNING”一致。
4. AC-11 的“50 条 ≤5 分钟”为真实模型口径；STUB 模式下由 `RemediationBatchIT` 端到端覆盖，时间远低于阈值，真实模型实测待 Key。

## [0.4.0-m4] - 2026-12-31

### 新增

- **F2 条款解读（MVP+）**：迁移 `V11__interpret_note.sql`；ai 扩展（`F2InterpretCommand/F2InterpretResult`、`AiGateway.interpretF2`、`StubF2Policy` 确定性结构化 JSON、OpenAI 兼容适配 + Schema 校验与 1 次修复重试、`f2-interpret@v1` 提示词、purpose=`F2_INTERPRET` 调用留痕）；`interpret` 模块（`POST /api/ai/clause-interpret` 七区块结构化输出、`QuoteChecker` 引用子串校验（违规丢弃→全部违规 `NOT_GENERATED`）、通用版/未核验/已废止告警、解读笔记 `POST/GET /api/interpret/notes` 与审计）；`kb` 端口 `clauseForInterpret`；错误码 `SAE-INT-1001/2001`；前端 `/interpret` 条款解读页（检索候选点选、七区块渲染、来源徽标、笔记）与检索页「解读」入口。
- 测试：后端新增 `AiStubF2PolicyTest`(6)、`QuoteCheckerTest`(5)、`AiProviderAdapterTest` +4、`InterpretIT`(6)、`InterpretDegradeIT`(1)，合计 375 全绿；前端 +15 用例（146）。`docs/05` 补 `SAE-INT-*`；OpenAPI 快照更新。

## [0.5.0-m5] - 2026-12-31

### 新增

- **迁移 `V12`–`V15`**：`issue`（7 态 CHECK、slots/followups/rule_snapshot/points/pending_evidence JSONB、乐观锁 version）、`issue_ledger`（`issue_id` 唯一兜底幂等）、`remediation`（LIVE/DRAFT_REFERENCE、issue_snapshot、corrective/preventive/extra_measures、exported_at/version）+ `remediation_version`（历史版本）、`idempotency_record`（24h 重放）。
- **问题单 F3（`com.sae.issue`，`/api/issues` 13 端点）**：创建 → `F3_EXTRACT` 六要素抽取（每槽带来源标签 `USER_INPUT/FOLLOW_UP/ENTERPRISE_PROFILE`；STUB 策略“宁缺勿编”：数量/日期/设备/场站/岗位/风险词表与正则，模糊词转追问，绝不编造）→ 追问表单（`supplement` 单接口一次/部分提交并自动重算）→ 规范文本（`NormalizedComposer` 确定性组装 + 【待补充】占位，不调 LLM）→ 挂用已发布条款/规则（`GET /api/rules?clauseId=` 新增过滤）→ **确定性规则引擎**（`rule.domain.RuleCalculator` + `rule.app.RuleEnginePortImpl`：FIXED 截断/RANGE 区间人工选择/STEP 整档；按黄金集裁决：数量 0 → CALCULATED 0 分、STEP 整档计分、RANGE 不受单条上限截断）→ 人工复核门禁（`submit-review` 校验关键事实+依据+扣分）→ `confirm`（Idempotency-Key 24h 重放、事务内 `ON CONFLICT DO NOTHING`、证据可后补 `PENDING_EVIDENCE` + 待补清单）→ 驳回/作废（台账行更新、统计“已作废 N 条（不计分）”）/复制（变化字段清空、扣分待重算）/后补证据/时间轴（审计聚合）。`issue.app.IssueReadPortImpl` 实现 `IssueReadPort` 供整改模块解耦。
- **复核台账（`com.sae.ledger`，`/api/ledger` 3 端点）**：列表（默认不含作废、`includeVoided` 切换）/统计（确认数/扣分合计（不含作废）/含作废合计/待人工核定/证据待补计数/按类型·等级·条款分组）/导出 xlsx（≤`sae.ledger.export-max-rows`=1000 行同步流，RFC 5987 文件名，`X-Export-Rows/Scope/Generated-At`，`CellSanitizer` 公式注入防护，作废行灰底标注“已作废（不计分）”，审计 `LEDGER_EXPORTED`）。
- **F4-1 单条整改（`com.sae.remediation`，`/api/remediations` 5 端点）**：基于已确认问题（LIVE）或草稿（DRAFT_REFERENCE 只读参考、不回写台账）生成纠正/预防（+SEVERE 附加）措施（动作/对象/程度/责任/时限/验证/来源标签；无档案 owner=【待确认责任部门】，时限按等级 24h/3 天/7 天）；`PATCH` 编辑产生新版本并保留历史（`REM_2004` 乐观锁冲突）；导出 docx（POI XWPF，含“草稿参考，未入台账/证据待补/演示数据”标识，RFC 5987 文件名，作废 409 `REM_2003`）；AI 失败透传 `SAE-AI-4001..4005`。
- **评测**：`IssueEvalIT` 黄金集 deduction 30 条（CALCULATED 13/13 一致率 100%、区间 6 条只给 min–max、阻断 11 条）+ noFabrication 10 条（黑名单零命中、占位符齐全）；报告 `docs/eval/reports/20261231-1245-m5-deduction.md`（含合成演示库口径声明）。
- **前端**：`/issues` 问题单工作台（新建预填示例句、状态筛选、待补充分组）、`/issues/:id` 详情（要素卡+来源徽标、追问表单部分提交、规范文本占位符高亮、依据与扣分区含区间人工选择、复核操作区（幂等键自动生成）、证据与待补清单、时间轴）、`/ledger` 复核台账（统计卡/筛选/含作废切换/xlsx 导出）、`/remediations/:id` 整改方案（措施行内编辑、版本历史、docx 导出）；检索页候选卡「带入问题单」入口。
- **通用**：`common.infra.IdempotencyRepository`（`idempotency_record` 24h 重放、`SYS_2002` 冲突、每小时过期清理）；错误码 `ISSUE_1001/2001/2002/2003/4001`、`REM_1001/2001/2002/2003/2004/4001`、`LEDGER_1001/1002`、`SYS_2002`；审计 15 个新动作；字典补 `issueTypes/severities/pointsStates/evidenceStatuses/slotSources/followupInputTypes`；ArchUnit 20 条（issue/ledger/remediation 白名单）。
- 测试：后端 **427 全绿**（新增 `RuleCalculatorTest` 9、`NormalizedComposerTest` 5、`IssueStateMachineTest` 2、`IssueIT` 6、`IssueEvalIT` 2、`LedgerIT` 6、`LedgerExportLimitIT` 1、`CellSanitizerTest` 3、`RemediationIT` 11、`RemediationDegradeIT` 1、`RemediationDocxWriterTest` 3）；前端 **194 用例全绿**（新增 issue/ledger/remediation 4 个 spec）。文档：`docs/10-M5验收记录.md` 新增；README/`docs/00`/OpenAPI 快照更新。

### 裁决（与规划文字的偏差）

1. 数量为 0 → `CALCULATED` 0 分（黄金集 d-008/d-015 期望 exact=0）；负数/缺失 → `PENDING_SUPPLEMENT`。
2. STEP 规则按“数量落入档 → 该档分值”整档计分（黄金集 `R-STEP-001` 口径），非“单价×档内次数”。
3. RANGE 区间分不受单条上限截断（黄金集 d-010~012）。
4. 规范文本由已确认事实确定性组装（不调 LLM）——`F3_NORMALIZE/F3_FOLLOWUP` purpose 预留未用；每句可回溯来源更防编造。
5. 台账导出为同步流（上限 1000 行，超限 400 提示缩小范围）；规划中“>500 行走 job”推迟到 M6 后评估。
6. 整改 docx 写出器位于 `remediation.app`（domain 禁依赖 POI）；“演示数据”标识由只读 SQL 联查 `is_custom_unverified`。

## [0.3.0-m3] - 2026-12-31

### 新增

- 数据库迁移（Flyway `V8`–`V10`）：`V8__ai_call_log.sql`（`ai_call_log`：`ai_call_id uuid` 唯一、purpose/status CHECK、tokens/耗时/缓存命中/引用对象/错误码/摘录）、`V9__retrieval.sql`（`retrieval_log`、`retrieval_feedback` 与 `kb_chunk_embedding` 的 HNSW 余弦索引 `idx_kb_chunk_embedding_hnsw`）、`V10__ai_call_log_status_widen.sql`（`ai_call_log.status` 放宽到 `varchar(32)`，容纳 `REJECTED_INSUFFICIENT_EVIDENCE`）。
- AI 网关模块（`ai`）：`AiGateway` 端口（`embed`/`rerankF1`/`recordSkipped` + `embeddingModelId/chatModelId/mode`）；`StubEmbedding`（字符 unigram+bigram 特征哈希，SHA-256 取桶，1024 维 L2 归一化，确定性）、`StubRerankPolicy`（按命中词数/精确条款号/RRF 名次判 STRONG/WEAK/NONE 与 HIGH/MEDIUM/LOW）、`StubAiProvider`；`OpenAiCompatibleAiProvider`（OpenAI 兼容 `/embeddings`、`/chat/completions`：连接/读取超时、429/401/403/5xx 映射、5xx 重试、JSON Schema 校验 + 1 次修复重试、注入扫描、`AI_NOT_CONFIGURED` 缺配置不阻止启动）；`AiInvocationService`（Caffeine 缓存、按日调用数/token 预算护栏、每次调用与拒答跳过写 `ai_call_log`、密钥不入日志）；`PromptTemplates` + `resources/prompts/f1-match/v1.md`（`f1-match@v1`）；`GET /api/ai/calls`、`GET /api/ai/calls/{aiCallId}`（ADMIN 全部、评估员仅本人；非法枚举 400、越权/不存在 404 `SAE-AI-4006`）；配置 `sae.ai.*`（base-url/api-key/模型名/批大小/重排上限/超时/重试间隔/缓存/预算）。
- 检索与 F1 匹配模块（`retrieval`）：`Glossary` + `resources/retrieval/glossary.txt`（12 条术语别名）、`QueryNormalizer`（NFKC/小写、条款号 token 识别、术语扩展、停用字过滤 bigram、词条上限 24）、`RrfFusion`（k=60，两路去重与并列规则）、`EvidenceJudge`（`clauseEvidence=0.6*余弦+0.4*min(命中词数/2,1)`、`evidenceScore=max`、拒答判定顺序 5 条）；`RetrievalAppService`（混合检索 → RRF → 证据阈值 → 重排 → 拒答/降级 → citations → 写 `retrieval_log`）；`RetrievalIndexService` + `KbIndexJobHandler`（`KB_INDEX`：按版本分批 32 条向量化、幂等重跑、`AI_NOT_CONFIGURED`/`AI_OUTPUT_INVALID` 永久失败码 `SAE-AI-4005`/`SAE-AI-4003`、严格限定“已发布现行生效”版本）；`FeedbackAppService`（反馈创建/列表、评估员仅自己、ADMIN 可看全部）；端点 `POST /api/retrieval/search`、`POST /api/retrieval/test`（ADMIN，含 `rawScores`/`timing`）、`GET /api/retrieval/status`（ADMIN）、`POST /api/retrieval/index`（ADMIN，`{versionId}`/`{all:true}`/`{}`，`Idempotency-Key`）、`POST /api/retrieval/feedback`、`GET /api/retrieval/feedback`；响应字段 `ai`（统一信封 + `aiStatus`/`degradeReason`/`warnings`/`suggestedActions`/`citations`）、`items`（可回链 clauseId/versionId/版本/状态/anchors/quote/chunkId/scoreBreakdown/source/relevance/confidence/matchReason/linkedRules）、`insufficientEvidence`/`insufficientReason`/`searchScope`/`expandedTerms`/`topScore`/`threshold`/`top1Cosine`/`keywordHitCount`/`evidenceScore`/`retrievalLogId`/`tookMs`/`timing`。
- 只读端口实现与挂钩：`kb.app.KbRetrievalPortImpl` + `kb.infra.KbRetrievalQuery`（关键词通道/向量通道/范围统计/可索引版本/切片读取/向量写入/已索引切片；检索 SQL 只查 `is_current` 且 `EFFECTIVE` 的已发布版本与生效切片）、`rule.app.RuleQueryPortImpl` + `RuleSummaryFormatter`（关联规则摘要中文描述）、`project.app.ProfileReadPortImpl`；`StandardAppService.publish` 与 `DemoDataService.importDemo` 成功后自动提交 `KB_INDEX` 任务（幂等键 `kb-index-<版本>-<indexVersion>`）。
- 前端：`types/retrieval.ts`、`api/retrieval.ts`、`utils/retrieval.ts`、`views/MatchView.vue`（`/match` 标准匹配：搜索框、筛选面板、候选卡片含条款/版本/状态/锚点/引文/关联规则/置信度与理由/分数拆解/反馈对话框、拒答面板、降级横幅、AI 信封与日志号）、`views/RetrievalTestView.vue`（`/kb/retrieval-test` 检索测试台，仅 ADMIN：rawScores、耗时分解、告警、扩展词、重建索引并轮询任务）、`components/match/{CandidateCard,InsufficientPanel,FeedbackDialog,SearchFilterPanel,ResultBanners}.vue`；菜单「标准匹配」「检索测试」，路由 `/match` 全部登录角色、`/kb/retrieval-test` 仅 ADMIN。
- 评测与黄金集：`backend/src/test/resources/golden/golden-set.jsonl` 扩到 105 条（检索 55 = 应命中 30（EXACT 5 / ORAL 15 / MULTI 10）+ 跨行业干扰 10 + 库外 10 + 注入 5；扣分 30；不编造 10；整改 10），与演示库条款正文最大字符重合率 0.2857（< 0.30），冻结 `datasetVersion=v1`；`golden/README.md`；`com.sae.eval.{EvalMetrics,GoldenSetTest(15),EvalMetricsTest(18),RetrievalEvalIT}`；`docs/eval/README.md`、`docs/eval/reports/20261231-1015-stub-chat-v0.md/.json`、`docs/eval/baseline-v1.json`。STUB 管线版实测：Top-3 召回 40/40=1.0000、MRR@5 0.9875、引用合法率 450/450=1.0000、引用忠实度 450/450=1.0000、库外拒答 10/10=1.0000、误拒 0/40=0.0000、注入结构安全 5/5；报告首页含“合成演示库，不代表真实标准库或真实模型表现”口径声明。
- 测试（后端共 352 个，全部通过）：新增 `AiStubPolicyTest`(17)、`AiProviderAdapterTest`(19，JDK `HttpServer` 假 OpenAI 兼容服务)、`AiCallLogIT`(8)、`QueryNormalizerTest`(10)、`RrfFusionTest`(6)、`EvidenceJudgeTest`(10)、`SearchRequestParserTest`(7)、`RuleSummaryFormatterTest`(4)、`RetrievalIT`(10)、`RetrievalIndexIT`(3)、`RetrievalDegradeIT`(2，`sae.ai.mode=REAL` 缺配置)、`RetrievalFeedbackIT`(3)、`RetrievalEvalIT`(1)、`EvalMetricsTest`(18)、`GoldenSetTest`(15)；ArchUnit 扩至 16 条（新增 `ai`/`retrieval` 依赖白名单，`common` 不得依赖 ai/retrieval）。前端 Vitest 121 个（12 个文件，新增 `utils/retrieval.spec.ts` 22、`api/retrieval.spec.ts` 10）。
- 文档：新增 `docs/09-M3验收记录.md`、`docs/eval/README.md` 与评测报告/基线；`docs/05-错误码约定.md` 补 `SAE-RET-*`/`SAE-AI-*` 码值；`docs/00-项目规划.md` 更新进度/下一步与 A.2（v1.8）；`README.md` 增 M3 能力与本地验证结果；重新生成 `docs/api/openapi.json`。

### 变更

- `ErrorCode` 新增 `RET_1001`(400)、`RET_2001`(404)、`RET_4001`(503)、`AI_1001`(400)、`AI_4001`(504)、`AI_4002`(429)、`AI_4003`(502)、`AI_4004`(503)、`AI_4005`(503)、`AI_4006`(404)；`AuditActions` 新增 `RETRIEVAL_FEEDBACK_CREATED`、`RETRIEVAL_INDEX_REQUESTED`；`/api/meta/dictionaries` 补 `purposes` 的 `EMBED_QUERY/EMBED_DOC`、`relevance`、`confidences`、`feedbackReasons`。
- `application.yml`：新增 `sae.ai.*`（base-url/api-key/chat-model/embedding-model/embedding-batch-size/rerank-max-candidates/embedding-dim/cache/预算/超时/重试）、`sae.retrieval.*`（keyword-top-n=40、vector-top-n=40、rrf-k=60、default-top-k=5、max-top-k=8、candidate-limit=8、embedding-weight=0.6、keyword-weight=0.4、min-evidence-score=0.45、top1-cosine-floor=0.50、glossary）；`.env.example` 补 REAL 模式变量说明（不写任何真实密钥）。
- 关键词粗排口径：`KbRetrievalQuery.keywordCandidates` 的排序表达式由“条款号命中 + 整句包含 + trgm 相似度”改为“条款号命中 + 整句包含 + 命中的查询词个数 + trgm 相似度（仅同分次序）”——修复“长条款命中多个关键词却排在短条款之后”的问题（如“机舱灭火器压力表”问题中 `SYN-LXFD-04-001` 由关键词第 6 位升到第 2 位，仅关键词降级时也能进入 Top-5）。
- 测试基类 `IntegrationTestBase.resetDatabase` 的 `TRUNCATE` 遇到后台任务 worker 持锁导致死锁/锁超时时短暂退避重试（演示导入/发布自动提交 `KB_INDEX` 后，上一用例任务可能尚未收尾）；`BatchJobIT` 中“未注册处理器 → 永久失败”的样例任务类型由 `KB_INDEX` 改为尚未实现的 `REMEDIATION_BATCH`（`KB_INDEX` 在 M3 已注册处理器）。

## [0.2.0-m2] - 2026-12-30

### 新增

- 数据库迁移（Flyway `V3`–`V7`）：`V3__file_and_kb.sql`（`file_object`、`standard_document`、`standard_version`、`kb_clause`，含部分唯一索引、CHECK、`pg_trgm` 索引）、`V4__kb_chunk.sql`（`kb_chunk`，`char_start/char_end` 精确指向条款正文）、`V5__kb_chunk_embedding.sql`（`vector(1024)` 空表，M3 写入并建 HNSW 部分索引）、`V6__scoring_rule.sql`（一版本一行、同编码仅一个 PUBLISHED+current、区间/有效期 CHECK）、`V7__job.sql`（`job`/`job_item`，6 态 + 5 类任务白名单 + 幂等键部分唯一索引）。
- 文件模块（`file`）：`FileStorage` 端口 + `LocalFileStorage`（sha256 命名、防路径穿越、临时文件 + 原子移动、幂等写、磁盘水位）；`FilePolicies`（kind 白名单、扩展名/魔数、20MB、PDF 200 页、文件名清理）；`FileAppService`（PDFBox 取页数、加密/损坏 PDF 允许入库但 `pageCount=null` 留给解析报 `SAE-KB-2004`、审计 `FILE_UPLOADED`）；`POST /api/files?kind=STANDARD_DOC|RULE_IMPORT`、`GET /api/files/{id}`、`GET /api/files/{id}/download`（ADMIN 任意、评估员仅本人上传，越权 404 `SAE-FILE-2001`；`nosniff`、`private, no-store`、RFC 5987 `Content-Disposition`）；multipart 超限处理器（413 `SAE-FILE-1002`）与 `spring.servlet.multipart` 配置。
- 批量任务底座（`batch`）：`JobRepository`（`FOR UPDATE SKIP LOCKED` 领取、attempt fencing 的心跳/进度/收尾/重排、租约回收三态、`ON CONFLICT` 幂等提交）、`JobWorker`（有界线程池、启动回收 + 定时回收、自动心跳、重试 ≤3、`JobPermanentException` 不重试、协作式取消、`LeaseLostException` 不覆盖终态）、`JobAppService`（权限过滤、取消）、`JobController`（`GET /api/jobs`、`GET /api/jobs/{id}`、`POST /api/jobs/{id}/cancel`）；`JobHandler`/`JobContext` SPI 让 batch 不认识业务模块。
- 标准知识库（`kb`）：题录/版本/条款全量接口（`/api/kb/documents`、`/{docId}`、`/{docId}/versions`、`/api/kb/versions/{vid}` 及 `/upload`、`/parse`、`/clauses`、`/apply-tags`、`/publish-check`、`/publish`、`/deactivate-preview`、`/deactivate`、`/reindex`、`/api/kb/clauses/{clauseId}` 的 PATCH/DELETE 与 `/split`、`/merge`）。
  - 解析：`KB_PARSE` 异步任务（PDFBox/POI 抽取；`ClauseSplitter` 按“第X条 / X.Y[.Z]”初切并排除非条款行；条款级页码/字符偏移锚点；强制/推荐启发式）；扫描件/加密/无文本/无条款结构/损坏 → 版本 `parseState=FAILED` + `parseErrorCode=SAE-KB-2004` + 任务 `FAILED`；重复条款号防御性保留首次出现。
  - 切片：`ChunkSplitter`（条款为最小单元；≤300 字整条 1 块；>300 字按段贪心 200–400 字、硬上限 600、<30 字零散段并入相邻；`content` 恒等于 `text_content.substring(charStart, charEnd)`；`embedding_text` 仅用于 M3 向量化）。
  - 校对与发布：编辑/拆分/合并/删除/批量标签（`If-Match` 乐观锁，冲突 `SAE-KB-2005`，非草稿 `SAE-KB-2003`）；`PublishChecklist` 阻塞项（`NO_CLAUSES`、`BLANK_CLAUSE_NO`、`DUPLICATE_CLAUSE_NO`、`EMPTY_CONTENT`、`MISSING_DOMAIN_TAGS`、`MISSING_REVIEWER`、`MISSING_EFFECTIVE_DATE`）与警告（`CUSTOM_UNVERIFIED`、`NO_ANCHORS`、`UNSPECIFIED_MANDATORY`）；一次性 `checkToken`；发布写入不可变 `snapshot`、`is_current` 切换、旧版本自动 `SUPERSEDED`、切片落 `kb_chunk`、`index_version`；停用/替代预览（`affectedIssues=0`，M5 接入问题单后生效）+ 一次性确认令牌（`SAE-KB-2007`）；废止后条款 `INVALID`、切片 `REPEALED/SUPERSEDED`、默认列表不返回（`includeInactive=true` 可追溯）；自定义标准 `isCustomUnverified` 贯穿文档/版本/快照；草稿对评估员统一 404。
- 评分规则（`rule`）：`RuleValidator`（FIXED/RANGE/STEP 分支、负分、`min>max`、阶梯连续/重叠/仅末档无上限、日期区间、编码格式）、`StepTierParser`（`1-2:1;3-:2` 文本与 JSON 两种语法）、`RuleImportRowParser` 与 `RuleFieldDiff`；`RuleAppService`（列表/详情/创建/更新/删除/新建版本/发布/停用；PATCH 未传不改、传 null 置空；旧 current 发布时自动 `DISABLED` 且不可原地改 `SAE-RULE-1003`）；`RuleImportService`（xlsx 表头映射、中文枚举/日期/布尔/阶梯解析、逐行错误、预览 CREATE/UPDATE_DRAFT/NEW_VERSION/UNCHANGED + changes、`commit=true` 遇错整批拒绝 `SAE-RULE-1002`、幂等重复导入全部 UNCHANGED）；导入模板生成（2 个 sheet）；`/api/rules` 全量端点与 `/import`、`/import-template`；评估员只读已发布当前版本。
- 合成演示数据与一键导入（`demo`）：`backend/src/main/resources/db/demo/demo-data.sql`（6 章 44 条自拟合成条款 + 合成锚点 + 44 切片；3 条已发布规则 `R-FIRE-001`/`R-FIRE-002`/`R-STEP-001`；企业档案 `示范陆上风电场（合成）` 与项目 `SYN-WIND-001`）；`POST /api/admin/demo/import`（ADMIN，幂等清理后重建，`sae.demo.enabled=false` 时 403，审计 `DEMO_DATA_IMPORTED`）。
- 前端：`api/{files,kb,rules,jobs,demo}.ts`、`types/{kb,rule,job}.ts`、`utils/{kb,rule,job}.ts`、`composables/useJobPolling.ts`；`KnowledgeBaseView`（新建题录、导入演示数据、未官方核验标签、筛选分页）、`DocumentDetailView`（题录编辑、版本表、新建版本）、`VersionReviewView`（版本信息、上传解析 + 任务轮询、条款列表与编辑/拆分/合并/删除/批量标签、发布校验清单与定位、发布、停用/替代、重建切片、评估员只读）、`RulesView`（规则列表/表单/阶梯编辑器/发布/停用/新建版本/只读详情/Excel 导入对话框）及 `components/kb/*`、`components/rule/*`；路由与菜单按角色控制（规则库仅 ADMIN）。
- 测试（后端共 217 个，全部通过）：新增单测 `FilePoliciesTest`(10)、`KbClauseSplitterTest`(11)、`KbChunkSplitterTest`(10)、`KbPublishChecklistTest`(10)、`RuleValidatorTest`(17)、`StepTierParserTest`(7)、`RuleImportRowParserTest`(9)、`RuleFieldDiffTest`(4)；集成 `FileIT`(10)、`BatchJobIT`(13)、`DemoDataIT`(9)、`DemoDataDisabledIT`(1)、`KbDocumentIT`(6)、`KbParseIT`(8，含 20 页 PDF 解析 <10s 计时断言)、`KbPublishIT`(7)、`KbClauseEditIT`(7)、`RuleIT`(10)、`RuleImportIT`(6)；ArchUnit 规则扩至 14 条（file/batch/kb/rule/demo 依赖白名单）。前端 Vitest 89 个（含 `api/kb.spec.ts`、`api/rules.spec.ts`、`utils/*.spec.ts`、`useJobPolling.spec.ts`）。
- 文档：`docs/05-错误码约定.md` 补 FILE/KB/RULE/JOB 码值；`docs/演示数据规格-v0.md` 更新为 M2 落库实际数据；新增 `docs/08-M2验收记录.md`；重新生成 `docs/api/openapi.json`（45 路径 / 57 操作）。

### 变更

- `ErrorCode` 新增 `KB-2006`（题录/版本乐观锁冲突）、`JOB-2003`（终态任务不可取消），并调整 `FILE-1001`/`RULE-1002` 等语义到 M2 定稿口径（见 `docs/05`）。
- `application.yml`：`sae.job.*`（池/租约/心跳/重试/轮询/回收间隔）、`sae.demo.enabled`、`spring.servlet.multipart.max-file-size/max-request-size`（默认 20MB/25MB，与 `sae.file.max-upload-mb` 联动）。
- `AuditActions` 新增 FILE/KB/RULE/JOB/DEMO 动作常量；`IntegrationTestBase` 测试放宽磁盘水位（`sae.file.disk-watermark=0.999`）并缩短任务轮询/回收间隔，`TestApi` 增加 `multipart`/`delete`/`awaitJob`。
- 演示数据导入 SQL 的删除顺序为 `kb_chunk_embedding → kb_chunk → scoring_rule → kb_clause → standard_version → standard_document → project → enterprise_profile`（按外键依赖）。

### 修复

- `POST /api/kb/versions/{vid}/parse` 对同一 `Idempotency-Key` 重复提交会回同一 job，但会把已解析版本的 `parseState` 重置为 `QUEUED`（M2 未处理该边界，前端成功后不重放同 key；M3 视需要收敛）。

### 已知限制（M2 时点）

- HNSW 向量索引未在 V5 创建：`kb_chunk_embedding` 为空表，M3 锁定 embedding 模型后按 `embedding_model_id` 建 HNSW 部分索引并写入向量。
- 停用/替代预览的受影响问题单/台账数在 M2 恒为 0（问题单与台账表 M5 才出现，届时接入真实统计）。
- 解析只支持文本型 PDF 与 `.docx`；扫描件/OCR 不支持（按规划放 P2）；PDF 中文字体依赖源文件内嵌 ToUnicode 映射。
- 认证/会话/任务队列仍为单实例内存 + 数据库；M6 之前不引 Redis/MQ（ADR-0008/0009/0014）。
- 前端页面交互只做了工具函数/API 封装/轮询单测，未做组件级自动化测试与浏览器 E2E（M7 视需要补 Playwright）。
- `scoring_rule` 只做规则库与版本发布，确定性扣分求值（规则引擎）在 M5 实现。

## [0.1.0-m1] - 2026-12-30

### 新增

- 数据库与迁移：`compose.yaml`（`postgres` 用 `pgvector/pgvector:pg16`，仅绑定 `127.0.0.1`，带健康检查，卷 `sae-pgdata`）；Flyway `V1__auth_and_audit.sql`（`vector`/`pg_trgm` 扩展、`app_user`、`audit_event` 及索引）、`V2__project_and_profile.sql`（`enterprise_profile`、`project`、部分唯一索引）。
- 统一后端底座（`common`）：RFC 9457 Problem Details（`ProblemBodies` / `GlobalExceptionHandler` / `ProblemResponseWriter`，含 `code/traceId/fieldErrors/currentVersion`）、`ErrorCode` 枚举（AUTH/PROJ/SYS）、`PageQuery`/`PageResponse`（`pageSize` 1–50）、`IfMatch` 解析、`X-Request-Id → X-Trace-Id` 的 MDC 过滤器。
- 认证与安全（`auth`）：`GET /api/auth/csrf`、`POST /api/auth/login`、`GET /api/auth/me`、`POST /api/auth/change-password`、`POST /api/auth/logout`；BCrypt(12)；CSRF 双提交（Cookie `XSRF-TOKEN` + Header `X-XSRF-TOKEN`）；登录时废弃旧 session（会话固定防护）；`session_epoch` 每请求比对（改密/重置/停用/改角色后旧会话下一次请求即 401）；首登/重置后强制改密拦截（其余接口 403 AUTH-2002）；密码策略（12–72 字节、≥3 类字符、不得等于用户名/旧密码、内置弱口令表）；登录失败限速（Caffeine，按 `username|IP` 连续 5 次锁 15 分钟，429）；首次启动管理员初始化（`SAE_ADMIN_USERNAME`/`SAE_ADMIN_INITIAL_PASSWORD`，缺失或不合策略 fail fast，不把密码写日志）。
- 用户管理（仅 ADMIN）：`GET/POST /api/admin/users`、`PATCH /api/admin/users/{id}`、`POST /api/admin/users/{id}/reset-password`；禁止停用/降级当前登录管理员自己；敏感变更写审计并使旧会话失效；任何响应不回显密码或哈希。
- 项目与企业档案（`project`）：`GET/POST /api/projects`、`GET/PATCH /api/projects/{id}`、`GET/PUT /api/projects/{id}/enterprise-profile`；任何登录用户可维护（需求 4.6）；`If-Match` 乐观锁（409 PROJ-2002 + `currentVersion`）；项目编号唯一（409 PROJ-2003）；新建项目自动创建空档案；企业档案缺失项 `missingFields`（6 项）。
- 审计（`audit`）：`AuditRecorder` 同步写入（与业务同事务）+ `GET /api/audit-events`（ADMIN，按分类/类型/操作者/对象/日期分页查询，`detail` 为 JSON）。
- 字典与配置：`GET /api/meta/dictionaries`（9 组枚举的 `{code,label}`：问题/扣分/AI 状态、等级、来源、用途、降级原因、建议动作、时限）、`GET /api/meta/config`。
- 后端测试：`IntegrationTestBase`（Testcontainers `pgvector/pgvector:pg16`）、`TestApi`（真实 session + CSRF 生命周期）；`AuthFlowIT`(12)、`AdminUserIT`(10)、`ProjectIT`(10)、`AuditQueryIT`(3)、`PasswordPolicyTest`(6)、`LoginThrottleTest`(3)、`ProfileCompletenessTest`(3)、`ArchitectureTest`(9 条规则)、`OpenApiSnapshotTest`；共 57 个测试。
- 前端：`src/api/http.ts`（Problem Details 归一化、CSRF 自动携带与 3002 重取重放 1 次、401 回调、请求 ID）、`api/{auth,meta,projects}`、`stores/{auth,meta}`、`AppLayout`（STUB 横幅、用户菜单、不可关闭的强制改密弹窗）、`LoginView`、`ProjectsView`、`ProjectDetailView`（基本信息 + 企业档案表单、未保存提示、409 冲突重载）、`WorkbenchView` 骨架、`ForbiddenView`、`NotFoundView`、`ChangePasswordDialog`、`PageHeader`/`ErrorPanel`/`EmptyState`/`StringListEditor`、`styles/tokens.css`；Vitest 23 条。
- 文档：`docs/06-免费与安全基线.md`、`docs/07-DockerDesktop常用界面中英对照.md`、`docs/adr/ADR-0015-持久层用JdbcClient手写SQL.md`；`docs/05` 补 AUTH/PROJ/SYS 子码；README 快速开始改为真实可执行步骤。
- 工程：`.env.example` 更新（本地 DB 默认 `sae`、管理员示例强密码、`SAE_SESSION_COOKIE_SECURE`），后端启动自动读取 `.env`（`spring.config.import: optional:file:./.env[.properties]`）；`scripts/check-env.sh` 自动探测用户目录 Docker CLI 并区分未安装/未启动。

### 变更

- 持久层：移除 MyBatis-Plus，改用 Spring `JdbcClient` + 手写参数化 SQL（ADR-0015 替代 ADR-0003）；新增 Caffeine（登录限速）。
- Flyway 改用 `spring-boot-starter-flyway`（Boot 4 自动配置按模块拆分，只有 `flyway-core` 不会执行迁移）。
- CSRF 处理器由 XOR 掩码改为明文令牌：`GET /api/auth/csrf` 返回的 token 与 `Set-Cookie: XSRF-TOKEN` 完全一致（前端从 cookie 取值放请求头）。
- 移除 M0 的无数据库冒烟测试（改用真实数据库集成测试底座）；OpenAPI 快照测试改用 Testcontainers 上下文。
- 本机 Maven 全局镜像由 `http://` 改为 `https://`（未入库）；Docker Desktop 4.103 官方仅英文界面，不采用第三方汉化包。

### 修复（M0 → M1 过程中发现并修复）

- `OffsetDateTime` 时区换算方法名用错（应为 `withOffsetSameInstant`）。
- 登录限速单例在集成测试间互相污染 → 增加仅测试用的 `LoginThrottle.clear()`，每个用例前清空。
- `GET /api/auth/csrf` 曾返回 XOR 掩码令牌，与 cookie 值不一致（真实浏览器写请求必 403；MockMvc 用响应体伪造 cookie 掩盖了问题）→ 改明文处理器，并在 `AuthFlowIT` 增加“响应体 token == Set-Cookie 值”断言防回归。

### 已知限制（M1 时点）

- 会话与登录限速在单实例内存中（重启需重登、不可多实例；ADR-0009/0014，按规划触发条件再切换）。
- 管理员用户管理暂无前端页面（接口与审计已完成；`/admin/*` 页面计划在 M6）。
- 本地管理员初始密码示例 `ChangeMe#Init2026` 仅用于首次登录，登录后强制修改；生产部署前必须替换。
- M2（知识库/标准解析/规则库）尚未开始。

## [0.0.1-m0] - 2026-12-30

### 新增

- 工程骨架：`backend/`（Java 21 + Spring Boot 4.2.1 + Maven Wrapper 3.9.9）与 `frontend/`（Vue 3 + TypeScript + Vite + Element Plus + Pinia + Vue Router）。
- 依赖探针通过：Boot 4.2.1、Spring Security 7、MyBatis-Plus 3.5.19（boot4 starter）、Flyway + PostgreSQL 驱动、pgvector-java、Spring AI 2.1.1（OpenAI starter，模型自动装配已关闭）、springdoc 3.3.1、Resilience4j 2.4.0、PDFBox 3.0.8、POI 5.5.1、ArchUnit 1.5.1、Testcontainers 1.21.4。
- 后端最小能力：`GET /api/system/ai-config`（免登录返回 `{aiMode}`）；冒烟测试（不连库上下文加载）、ArchUnit 3 条起始规则、`OpenApiSnapshotTest` 与 `docs/api/openapi.json` 快照。
- 前端最小能力：首页骨架、`normalizeAiMode/isStubMode` 工具函数与 Vitest 用例；ESLint 9.x（flat config）、`vue-tsc` 类型检查、生产构建。
- 工程规范：`.env.example`、`scripts/check-env.sh`、`.github/workflows/ci.yml`（`backend` / `frontend` / `contract` 三个检查）。
- 文档：ADR-0001…ADR-0014 落档；`docs/05-错误码约定.md`；`docs/演示数据规格-v0.md`；黄金集初稿 `backend/src/test/resources/golden/golden-set.jsonl`。

### 决策与变更

- 仓库转为 Public，提交邮箱统一重写为 GitHub noreply；`main` 启用分支保护（需 PR、禁强推、禁删除、线性历史、含管理员）。
- Spring AI 的 OpenAI 自动装配在 STUB 模式下通过 `spring.ai.model.*=none` 关闭，避免缺 Key 启动失败；真实调用在 M3 由 `ai` 模块适配器接管。
- POI 采用 5.5.1（规划基线 5.x）；Boot 4.2.1 无 `spring-boot-starter-aop`，未引入（Resilience4j 不需要）。

### 已知限制（M0 时点）

- Docker Desktop 尚未装好（安装器需要管理员授权）；因此数据库容器、Testcontainers 集成测试与 Flyway 迁移在 M1 开始前补齐。
- 本机 `JAVA_HOME` 仍指向 Java 8；运行后端前需临时指定 `JAVA_HOME=D:/Java/jdk21`（见 README）。
- `scripts/check-env.sh`、M0 说明中的“CI 绿”以推送后 GitHub Actions 实际运行结果为准。
