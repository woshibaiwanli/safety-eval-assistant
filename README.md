# 安全评估助手（safety-eval-assistant）

面向安全管理体系评估员的 AI 辅助 Web 工具（练手项目）：围绕“查标准 → 解条款 → 写问题 → 定扣分 → 出整改”的真实流程，做一条**可溯源、可计算、可复核**的工作流，而不是一个会编法条的聊天机器人。

> **项目定位**：Java 全栈方向学生的单人练手项目；不会投入真实业务使用，演示数据自拟，但按“可上线”的工程标准规划、实现与验收。
>
> **当前状态**：规划 M0–M7 **全部里程碑已交付**（`v0.0.1-m0` … `v1.0.0`）；**v1.1.0 完成 Agent 化改造**（`agent` 模块：ReAct 循环、工具注册与调用、会话记忆、运行状态持久化，全部落 PostgreSQL；统一模型档案配置 `sae.ai.profiles` + `chat-profile`）；**v1.2.0 完成统一入口清理与生产化收口**：**以 Agent 为统一对话入口**——登录即进入 `/agent` 智能工作台（真实业务概览 + 快捷业务模块 + 对话），删除与 Agent 重叠的旧页面 `/match`、`/interpret`、`/kb/retrieval-test` 与 M1 占位工作台（旧地址全部重定向），Agent 做不了的业务保留为独立模块；新增管理员「系统管理」页 `/admin`（用户管理 / AI 调用记录 / 审计日志）；全站视觉刷新。**Agent 架构与使用指南见 [`docs/12-Agent架构与使用指南.md`](docs/12-Agent架构与使用指南.md)，清理与影响范围清单见 [`docs/13-M9清理与生产化记录.md`](docs/13-M9清理与生产化记录.md)。** 本地已接入真实模型（通义系 MaaS：`qwen-flash-2025-07-28` + `qwen3.7-text-embedding-flash`）并通过真机冒烟。

## 先看什么

| 顺序 | 文档 | 内容 |
|---|---|---|
| 1 | [`docs/00-项目规划.md`](docs/00-项目规划.md) | 完整交付规划：目标范围、技术架构、目录结构、M0–M7 里程碑、WBS、假设/待确认、风险、验收、决策与权衡 |
| 2 | [`docs/01-需求修订说明.md`](docs/01-需求修订说明.md) | 原文核对结论与理由：20 项问题、修订处理、来源链接 |
| 3 | [`docs/02-需求规格说明-v1.0.md`](docs/02-需求规格说明-v1.0.md) | 修正后的需求基线，开发与验收以此为准 |
| 4 | [`docs/03-Git与GitHub单人工作流.md`](docs/03-Git与GitHub单人工作流.md) | 面向零团队经验：分支、提交、PR、远程同步、标签与常见坑 |
| 5 | [`docs/04-测试与验收计划-v1.0.md`](docs/04-测试与验收计划-v1.0.md) | 34 条关键用例、AI 评测 105 条口径与公式、安全/性能清单、12 条发布门禁、两份 UAT 脚本 |
| 6 | [`docs/05-错误码约定.md`](docs/05-错误码约定.md) | Problem Details 响应形态、`SAE-<域>-<4位>` 命名规则与已落地码值（AUTH/PROJ/SYS 等） |
| 7 | [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md) | 免费/开源许可与费用清单、AI 成本护栏、依赖来源与密钥规则 |
| 8 | [`docs/07-DockerDesktop常用界面中英对照.md`](docs/07-DockerDesktop常用界面中英对照.md) | Docker Desktop 官方仅英文界面；常用菜单中英对照与命令 |
| 9 | [`docs/演示数据规格-v0.md`](docs/演示数据规格-v0.md) | 陆上风电合成演示场景：企业档案、合成标准条款、规则 `R-FIRE-001` 等、5 条演示问题 |
| 10 | [`docs/adr/README.md`](docs/adr/README.md) | ADR-0001…0015 索引（架构决策记录；ADR-0015 替代 ADR-0003） |
| 11 | [`CHANGELOG.md`](CHANGELOG.md) | 每个版本的变更记录 |
| 12 | [`docs/12-Agent架构与使用指南.md`](docs/12-Agent架构与使用指南.md) | **v1.1.0 新增**：Agent 架构（ReAct/工具/记忆/状态）、统一模型配置切换、目录与模块职责、运行验证与排错 |
| 13 | [`docs/13-M9清理与生产化记录.md`](docs/13-M9清理与生产化记录.md) | **v1.2.0 新增**：统一入口清理清单（删除/合并/保留/影响范围）、系统管理与工作台改造、验证结果 |

## 规划结论（一页版）

- **项目名与目录**：`D:/Java/aspire/safety-eval-assistant`。
- **核心原则**：标准原文只来自已发布知识库；扣分只由规则引擎按规则表计算；AI 只做抽取、匹配、归类和文字组织；所有结论先经人工复核再入台账；默认只用自拟演示数据。
- **技术基线**：Java 21 + Spring Boot 4.2.1 + Spring MVC + Spring Security 7（会话 + CSRF）+ Spring `JdbcClient` 手写 SQL（ADR-0015，M1 实测后替代 MyBatis-Plus）+ Flyway + PostgreSQL 16 + pgvector + Spring AI 2.1.1（OpenAI 兼容接口，可替换 Stub）；前端 Vue 3 + TypeScript + Vite + Element Plus + Pinia + Vue Router；单机 Docker Compose 部署；GitHub Actions CI。
- **范围**：MVP = M0–M3 + M5（知识库 + F1 匹配 + F3 规范化/扣分/复核台账 + F4 单条整改）；F2 条款解读（M4）为 MVP+；v1.0 = M0–M7。OCR、多行业、SSO、外部系统 API 对接放 P2。
- **排期**：不作硬约束（练手项目，按里程碑完成即可）；人日估算只用于任务拆分与裁剪顺序。
- **已确认决策（2026-12-29）**：D1 确认方案；D4 允许装 Docker Desktop；D5 代建并维护 GitHub 仓库；D6 只做陆上风电合成演示场景；D11 排期不设硬性期限。
- **成本与安全前提（2026-12-30）**：尽量使用免费软件/服务且靠谱、实用、安全——核心链路全部免费开源；AI 默认 `STUB` 零成本，真实模型调用只在确认供应商与日预算后于 M3 启用；不用第三方改包（含 Docker 汉化包）；详见 [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md)。
- **仓库**：公开仓库 [`woshibaiwanli/safety-eval-assistant`](https://github.com/woshibaiwanli/safety-eval-assistant)（Public）；`main` 已开分支保护（需 PR、禁强推、禁删除、线性历史、含管理员）；提交作者 `woshibaiwanli`，邮箱使用 GitHub noreply。

## 里程碑进度

| 里程碑 | 标签 | 状态 |
|---|---|---|
| M0 工程基座（骨架、依赖探针、CI、ADR、演示数据规格 v0） | `v0.0.1-m0` | 已完成（2026-12-30） |
| M1 工程底座、认证与项目档案 | `v0.1.0-m1` | 已完成（2026-12-30） |
| M2 知识库、标准解析与规则库 | `v0.2.0-m2` | **已完成（2026-12-30）** |
| M3 检索、F1 匹配与评测 | `v0.3.0-m3` | **已完成（2026-12-31）** |
| M4 F2 条款解读（MVP+） | `v0.4.0-m4` | **已完成（2026-12-31）** |
| M5 规范化/扣分/复核台账 + F4 单条（MVP 完成） | `v0.5.0-m5` | **已完成（2026-12-31）** |
| M6 F4 批量整改与异步任务 | `v0.6.0-m6` | **已完成（2026-12-31）** |
| M7 质量加固、部署与验收发布 | `v1.0.0` | **已完成（2026-12-31）**；`v1.0.1` 修复 KB_INDEX 分批读配置 |
| M8 Agent 化改造（ReAct/工具/记忆/状态 + 统一模型配置） | `v1.1.0` | **已完成（2026-12-31）** |
| M9 统一 Agent 入口清理 + 生产化收口（系统管理 / 工作台 / 视觉） | `v1.2.0` | **已完成（2026-12-31）** |

**M1 已实现的能力**（细节见 [`CHANGELOG.md`](CHANGELOG.md)）：

- 数据库基线：`compose.yaml`（`pgvector/pgvector:pg16`，只监听本机）+ Flyway `V1`（扩展/`app_user`/`audit_event`）+ `V2`（`enterprise_profile`/`project`）。
- 统一契约：RFC 9457 Problem Details（`code`/`traceId`/`fieldErrors`/`currentVersion`）、`SAE-<域>-<4位>` 错误码、`X-Trace-Id`、分页 `page/pageSize≤50`。
- 认证与安全：`/api/auth/csrf`、登录/登出/me/改密；CSRF 双提交（`XSRF-TOKEN` cookie + `X-XSRF-TOKEN` 头）；会话固定防护；`session_epoch` 即时踢旧会话；首登/重置后强制改密；密码策略；登录失败限速（5 次锁 15 分钟）；RBAC（ADMIN/ASSESSOR）。
- 用户管理（ADMIN）：列表/新建（临时密码）/改显示名与角色与状态/重置密码/停用；不能停用或降级自己。
- 项目与企业档案：任何登录用户可维护；`If-Match` 乐观锁（冲突 409 + `currentVersion`）；企业档案 6 项完整性 `missingFields`。
- 审计：登录成功/失败/限速/登出/改密、用户与项目与档案变更全部落 `audit_event`；ADMIN 可按分类/类型/操作者/对象/日期查询。
- 前端：`/login`、强制改密弹窗（不可关闭）、`/workbench` 骨架、`/projects`（筛选/分页/新建）、`/projects/:id`（基本信息 + 企业档案表单）、`/403`、`/404`；STUB 全局横幅；Axios 统一 Problem Details / CSRF 重取重放 / 401 处理。

**M3 已实现的能力**（细节见 [`CHANGELOG.md`](CHANGELOG.md)，验收映射见 [`docs/09-M3验收记录.md`](docs/09-M3验收记录.md)，评测方法与报告见 [`docs/eval/README.md`](docs/eval/README.md)）：

- 数据库（Flyway `V8`–`V10`）：`ai_call_log`（每次模型/嵌入调用与“拒答跳过”留痕：用途、模型、耗时、token、缓存、降级原因）、`retrieval_log`（每次检索的入参、范围、分数、是否拒答/降级、AI 状态）、`retrieval_feedback`（候选与拒答的人工反馈：不相关/跨行业/条款号错/引文不符，状态 `PENDING/ACCEPTED/REJECTED`）；`kb_chunk_embedding` 加 HNSW 余弦索引；`V10` 把 `ai_call_log.status` 放宽到 `varchar(32)` 以容纳 `REJECTED_INSUFFICIENT_EVIDENCE`。
- AI 网关（`ai`）：`AiGateway` 自有端口（embedding 查询/文档向量化、F1 重排、拒答留痕），两种模式按 `SAE_AI_MODE` 切换：默认 `STUB`（字符 unigram+bigram 特征哈希到 1024 维确定性向量 + 规则化重排，零成本、无外网、可重复）；`REAL` 走 OpenAI 兼容 `/embeddings` 与 `/chat/completions`（`AI_BASE_URL`/`AI_API_KEY`/模型名，缺配置时调用即降级、不阻止启动、不落密钥）；超时/限流/输出非法/预算耗尽逐项映射为降级原因；进程内 Caffeine 缓存与按日调用数/token 预算护栏（`sae.ai.daily-call-limit`、`daily-token-budget`）；提示词模板 `prompts/f1-match/v1.md`（`f1-match@v1`），注入扫描 `InjectionScanner`；`GET /api/ai/calls`、`GET /api/ai/calls/{aiCallId}`（ADMIN 全部、评估员仅本人；不含任何密钥）。
- 检索与 F1 匹配（`retrieval`）：查询归一化 + 术语表扩展（`retrieval/glossary.txt` 12 条，如 灭火器→灭火器材/消防器材）+ 停用字 bigram 切词；关键词通道（条款号/标题/正文 ILIKE + trgm 相似度，按命中查询词数粗排）+ 向量通道（pgvector 余弦，HNSW，按 `embedding_model_id` 过滤）经 RRF（k=60）融合；默认只检索“当前版本 + 生效条款且已发布”的切片，默认包含已校对的自定义标准并打 `CUSTOM_UNVERIFIED` 提醒，`includeHistory`/`mandatoryOnly`/`industry`/`domain`/`libraryIds` 可过滤；证据分 `0.6*余弦 + 0.4*min(命中词数/2,1)` 与 `0.45` 阈值，外加 `keywordHitCount==0 && top1Cosine<0.50` 等规则，未过阈值直接拒答（`INSUFFICIENT_EVIDENCE` + `insufficientReason` + 已检索范围 `searchScope` + 建议动作 `ADD_KEYWORDS`/`MANUAL_PICK_CLAUSE`/`UPLOAD_STANDARD`/`ENABLE_HISTORY`/`RETRY`），不返回“最像的一条”；通过阈值后调重排模型，输出每候选 `relevance`（STRONG/WEAK/NONE）、`confidence`、`matchReason`，`NONE` 丢弃，仍无可靠依据转拒答；每条候选带 `clauseId/standardVersionId/standardNo/versionLabel/effectStatus/anchors(页码+字符偏移)/quote（条款原文）/chunkId/scoreBreakdown/source(KEYWORD|VECTOR|BOTH)/linkedRules`，`ai.citations` 与 items 对齐；Embedding 不可用 → 仅关键词并标 `DEGRADED/EMBEDDING_UNAVAILABLE`；重排不可用/超时/限流/输出非法/未配置 → 候选照常返回 + `aiStatus=NOT_GENERATED` + `degradeReason`；AI 永不产出分值/等级（响应无 `points/score/level` 字段），疑似注入输入/输出打 `INJECTION_SUSPECTED` 并只当数据；返回 `topScore/threshold/top1Cosine/keywordHitCount/evidenceScore/expandedTerms/retrievalLogId/tookMs/timing`；`/test` 额外返回 `rawScores`（仅 ADMIN）。
- 索引任务（`KB_INDEX`）：发布标准（`kb` 发布流程）、演示数据导入后自动提交；按版本分批（每批 32 条）向量化并写入 `kb_chunk_embedding`（同版本同模型旧向量置 `is_active=false` 后插入新行，回写 `standard_version.embedding_model_id/index_version/chunk_count`），幂等可重跑；`POST /api/retrieval/index`（ADMIN，body `{versionId}` 或 `{all:true}` 或 `{}`，支持 `Idempotency-Key`）→ 202 + 任务；`GET /api/retrieval/status`（ADMIN：模式/模型/文档/版本/条款/切片/已索引切片/术语表数）。
- 反馈与审计：`POST /api/retrieval/feedback`（登录，reason ∈ `NOT_RELEVANT/CROSS_INDUSTRY/WRONG_CLAUSE_NO/QUOTE_MISMATCH`，可带 `retrievalLogId`/`clauseId`/`note`）、`GET /api/retrieval/feedback?mine&state`（评估员仅自己、ADMIN 可看全部）；审计 `RETRIEVAL_FEEDBACK_CREATED`、`RETRIEVAL_INDEX_REQUESTED`。
- 前端：~~`/match`（标准匹配）与 `/kb/retrieval-test`（检索测试台）~~ —— **v1.2.0 起收敛到 Agent**：检索/解读由 `/agent` 的 `kb_search`、`clause_interpret` 承接（最终答复列条款号+原文摘录与结构化解读），索引状态与重建在「知识库 → 索引管理」（ADMIN）；旧 `/match`、`/interpret` 重定向到 `/agent`，`/kb/retrieval-test` 重定向到 `/kb`（详见 `docs/13`）。
- 评测：`backend/src/test/resources/golden/golden-set.jsonl` 扩到 **105 条**（检索 55 = 应命中 30（条款号精确 5/口语 15/多条款 10）+ 跨行业干扰 10 + 库外 10 + 注入 5；扣分 30；不编造 10；整改 10），与演示库条款正文最大字符重合率 0.2857（< 0.30），冻结为 `datasetVersion=v1`；`com.sae.eval.RetrievalEvalIT` 驱动 `POST /api/retrieval/search` 实测 55 条检索样本并断言六项指标；`-Deval.write=true` 输出 `docs/eval/reports/<yyyyMMdd-HHmm>-<modelId>.md/.json` 与 `docs/eval/baseline-v1.json`。STUB 管线版实测（2026-12-31）：Top-3 召回 40/40=1.0000（≥0.85）、MRR@5 0.9875（≥0.75）、引用合法率 450/450=1.0000（硬门禁）、引用忠实度 450/450=1.0000（≥0.95）、库外拒答 10/10=1.0000（≥0.90）、误拒 0/40=0.0000（≤0.20）、注入结构安全 5/5、输入重合率 0.2857（<0.30）。**口径**：合成演示库 + STUB 模式，不代表真实标准库或真实模型表现；真实模型版需配置 `.env`（`SAE_AI_MODE=REAL`、`AI_BASE_URL`、`AI_API_KEY`、`SAE_AI_CHAT_MODEL`、`SAE_AI_EMBEDDING_MODEL`（1024 维））后用同一命令重跑并留档。

**M2 已实现的能力**（细节见 [`CHANGELOG.md`](CHANGELOG.md)，验收映射见 [`docs/08-M2验收记录.md`](docs/08-M2验收记录.md)）：

- 数据库（Flyway `V3`–`V7`）：`file_object`、`standard_document` / `standard_version` / `kb_clause`、`kb_chunk`、`kb_chunk_embedding`（空表，M3 写入）、`scoring_rule`、`job` / `job_item`；全部带 CHECK、部分唯一索引与软删除。
- 文件（`file`）：`POST /api/files?kind=STANDARD_DOC|RULE_IMPORT`（扩展名/魔数、20MB、PDF 200 页、磁盘水位 90%、sha256 落盘）、元数据、鉴权下载（越权 404、`nosniff`、`no-store`、RFC 5987 文件名）。
- 标准知识库（`kb`）：题录/版本 CRUD、上传 + 异步解析（`KB_PARSE` 任务，PDFBox/POI 抽取、页码/字符偏移锚点、条款号/标题/强制属性初切，扫描件/加密/无结构 → `SAE-KB-2004`）、条款校对（编辑/拆分/合并/删除/批量标签，`If-Match` 乐观锁）、发布前校验（阻塞项定位到条款）、发布（不可变快照 + 切片 `kb_chunk` + 旧版本自动被替代）、停用/替代（影响预览 + 一次性确认令牌，不删数据只置状态）、重建切片（`KB_REINDEX`）、自定义标准 `未官方核验` 标识；草稿对评估员一律 404，废止后默认列表不返回。
- 评分规则（`rule`）：固定分/区间分/阶梯分三类规则 CRUD 与完整校验、发布版本（旧版自动 `DISABLED`，已发布/已停用不可原地改）、Excel 模板下载、导入预览（CREATE/UPDATE_DRAFT/NEW_VERSION/UNCHANGED + 逐行错误）与整批提交、评估员只读已发布当前版本。
- 批量任务底座（`batch`）：`job` 表 + 有界线程池、`FOR UPDATE SKIP LOCKED` 领取、租约 60s / 心跳 15s / 重试 ≤3、协作式取消、启动与定时回收、`JobHandler` SPI；`GET /api/jobs`、`GET /api/jobs/{id}`、`POST /api/jobs/{id}/cancel`。
- 演示数据（`demo`）：`POST /api/admin/demo/import` 一键幂等导入合成标准《陆上风电评估演示标准（合成）》（`SYN-LXFD-2026`，6 章 44 条 + 44 切片 + 合成锚点）、3 条已发布规则（`R-FIRE-001`、`R-FIRE-002`、`R-STEP-001`）、企业档案 `示范陆上风电场（合成）` 与项目 `SYN-WIND-001`。
- 前端：`/kb`（文档列表、新建题录、导入演示数据、未官方核验标签）、`/kb/:docId`（题录详情/编辑、版本列表、新建版本）、`/kb/versions/:id/review`（上传解析+任务轮询、条款校对/拆分/合并/批量标签、发布校验定位、发布、停用/替代、重建切片）、`/rules`（规则列表/表单/发布/停用/新建版本、Excel 导入对话框、仅 ADMIN）。

**M4 已实现的能力**（F2 条款解读，MVP+；细节见 CHANGELOG）：

- `POST /api/ai/clause-interpret`：单条条款 + 可选项目档案 → 七区块结构化解读（原文与适用范围/要求点带原文·推演标签/核查清单 资料·现场·人员/高频问题带规则库·AI 推演来源标签/责任建议/关联评分规则/待补充信息）；`QuoteChecker` 保证引用为条款原文子串（违规丢弃，全部违规 → `NOT_GENERATED`）；无档案 → 通用版提示；**不生成分值**；提示词 `f2-interpret@v1`；补充说明注入扫描。
- 条款解读由 `/agent` 的 `clause_interpret` 工具承接（七区块要点在答复中分点呈现；`POST /api/ai/clause-interpret` 保留为系统 API）；解读笔记接口与 `/interpret` 页面于 **v1.2.0 下线**（`interpret_note` 表与历史数据保留）；`V11 interpret_note`；错误码 `SAE-INT-*`。

**M5 已实现的能力**（MVP 完成；细节见 CHANGELOG，验收映射见 [`docs/10-M5验收记录.md`](docs/10-M5验收记录.md)）：

- **问题单 F3**（`/api/issues` 13 端点）：口语输入 → `F3_EXTRACT` 抽取六要素槽（每个槽带来源标签 `USER_INPUT/FOLLOW_UP/ENTERPRISE_PROFILE`，STUB 用词表/正则“宁缺勿编”，模糊词转追问绝不编造日期/编号/分值）→ **一张待填追问表单**（一次可部分提交、`supplement` 单接口自动重算规范文本与扣分、可存待补充草稿）→ 规范文本（`NormalizedComposer` 确定性组装，缺失槽【待补充：X】占位，不调 LLM）→ 挂用已发布条款/规则 → **确定性规则引擎**（FIXED 截断/RANGE 区间人工选择/STEP 整档；`R-FIRE-001` 2 具 → 2 分，计算式可追溯）→ 人工复核门禁（submit-review 校验关键事实+依据+扣分）→ **确认入台账**（幂等键重放、事务内 `ON CONFLICT DO NOTHING`、证据可后补 → `PENDING_EVIDENCE`+待补清单）→ 驳回/作废（不计分但统计显式显示）/复制（变化字段清空、扣分待重算）/后补证据/时间轴（审计聚合）。
- **复核台账**（`/api/ledger`）：列表/统计（确认数/扣分合计/作废 N 条不计分/待人工核定/证据待补计数/按类型·等级·条款分组）/导出 xlsx（≤1000 行同步流、RFC 5987 文件名、**公式注入防护**、作废行灰底标注）。
- **F4-1 单条整改**（`/api/remediations`）：基于已确认问题（或带“草稿参考，未入台账”标识的草稿）生成纠正/预防（+严重问题附加）措施（动作/对象/程度/责任/时限/验证，无档案显示【待确认责任部门】，时限按等级 24h/3 天/7 天）；编辑产生新版本并保留历史；导出 docx（POI XWPF，带草稿参考/证据待补/演示数据标识，RFC 5987 文件名）；作废问题不参与导出。
- **评测**：`IssueEvalIT` 跑黄金集 deduction 30 条（CALCULATED 13/13 与期望一致率 100%、区间 6 条只给 min/max、阻断 11 条）+ noFabrication 10 条（占位符齐全、黑名单零命中），报告 `docs/eval/reports/20261231-1245-m5-deduction.md`；幂等表 `idempotency_record`（`V15`）支撑确认/作废/复制 24h 重放。
- **前端**：`/issues` 问题单工作台（新建/筛选/待补充分组）、`/issues/:id` 详情（要素卡+来源徽标、追问表单、规范文本、依据与扣分区含区间人工选择、复核操作区、时间轴）、`/ledger` 复核台账（统计卡/筛选/导出）、`/remediations/:id` 整改方案（措施行内编辑/版本历史/docx 导出）；检索页「带入问题单」入口。

**M6 已实现的能力**（F4-2 批量整改；细节见 CHANGELOG）：

- 批量导入闭环：`GET /api/remediations/batch/template`（xlsx 模板）→ `POST /api/files?kind=REMEDIATION_BATCH`（xlsx/docx ≤20MB）→ `POST /api/remediations/batch/preview`（同步解析 + 逐行校验：问题单存在/已确认/归属/无既有方案，统计有效·错误·跳过、预计调用数、当日额度）→ `POST /api/remediations/batch`（`Idempotency-Key` 必填；ERROR 行拦截 `REM-1003`；单用户并发 ≥2 拦截 `REM-1004`；预算超限 `AI-4004`）→ 202 任务。
- `REMEDIATION_BATCH` 任务处理器：每行一个短事务、行级失败不中断（部分成功 → `PARTIAL`）、`SKIP` 已有方案行、协作式取消在行边界收敛、幂等可重跑（已成功行保留不重复生成）。
- **通用行级重试**：`POST /api/jobs/{jobId}/items/{itemId}/retry` 与 `POST /api/jobs/{jobId}/items/retry {onlyFailed:true}`（attempt 上限 `JOB-2004`），重试后仅处理未成功行、成功行不重复。
- 错误报告与结果导出 xlsx（行号/列名/原因、公式注入防护）；docx 约定模板解析（每段“问题单ID：…”）。
- 前端 `/remediations/batch` 批量整改页（拖拽上传 → 预览表 → 提交 → 进度轮询 → 错误报告/结果导出 → 仅重传错误行）。

**M9 已实现的能力（统一 Agent 入口清理与生产化，v1.2.0；完整删除/合并/保留/影响范围清单见 [`docs/13-M9清理与生产化记录.md`](docs/13-M9清理与生产化记录.md)）**：

- **统一入口**：登录后默认进入 `/agent`「智能助手」工作台——时段问候 + 真实业务概览（台账已确认/扣分合计、待人工核定、证据待补、待办问题单，全部来自 `/api/ledger/stats` 与 `/api/issues`，加载骨架、失败降级可重试）+ Agent 做不了的业务快捷卡片（问题单、复核台账、批量整改、知识库、项目；ADMIN 另有规则库、系统管理）+ 示例问题 + 复核声明；不自动选中历史会话，点击左侧会话再进入对话。
- **清理重复能力**：删除前端 `MatchView` / `InterpretView` / `RetrievalTestView` / `WorkbenchView` 及 5 个 match 组件、`api/interpret`、`utils/interpret`、`utils/retrieval`、`types/interpret`、`types/retrieval`（必要函数迁入 `utils/kb.ts`、`types/kb.ts`），`api/retrieval` 仅留索引状态/重建；后端下线 `POST /api/interpret/notes*`、`POST/GET /api/retrieval/feedback`、`POST /api/retrieval/test`（删 13 个类/文件与 5 个关联用例）；`/api/meta/dictionaries` 移除 `feedbackReasons`、`purposes` 对齐枚举；OpenAPI paths 86→82、operations 105→99。
- **能力承接**：F1 检索 → Agent `kb_search`；F2 解读 → Agent `clause_interpret` + 提示词结构化（要求点 / 核查清单 / 高频问题 / 关联规则）；索引状态与重建 → 知识库页「索引管理」弹窗（ADMIN，`IndexManageDialog.vue`，状态+进度条+重建全部+任务轮询）；旧地址 `/`、`/workbench`、`/match`、`/interpret` → `/agent`，`/kb/retrieval-test` → `/kb`，无失效入口。
- **系统管理 `/admin`（ADMIN，新增）**：用户管理（关键词/角色/状态筛选、分页、新建、编辑、启用/停用（不可停用自己）、重置密码（密码策略实时校验））、AI 调用记录（purpose/status 筛选、分页、详情含请求/响应摘录、tokens、耗时、错误码、traceId）、审计日志（分类/事件类型/对象类型/日期范围筛选、分页、详情 JSON）。
- **视觉与文案**：`tokens.css` 阴影/圆角/surface/focus-ring 与现代 Element Plus 覆盖（保留既有 `--sa-*` 变量）；顶栏 sticky + 盾形品牌标 + 图标胶囊导航 + 用户首字母头像；登录页双栏视觉；Agent 对话气泡/卡片化输入区；删除 M1 占位工作台与全部开发期文案（STUB 提示改为「当前为离线演示模式」）。
- **保留**：V1–V17 表与历史数据（`retrieval_feedback`、`interpret_note` 保留但无读写路径）、全部业务模块与 API（`/api/retrieval/search`、`/api/ai/clause-interpret`、`/api/ai/calls`、`/api/audit-events`、`/api/admin/users` 等）、Agent 4 工具/记忆/状态与 `scripts/agent-smoke.mjs`。
- **验证**：后端 **578 测试全绿**（Surefire 390 + Failsafe 188；减少 5 个均属被下线接口直接相关用例）；前端 **214 单测**（21 文件）+ lint/typecheck/build 全绿；真实模型真机冒烟 **30 项全过**（旧端点 404、Agent 检索+规则/规则查询/结构化解读/台账统计、`/admin` 数据源、索引状态）。

**M8 已实现的能力（Agent 化改造，v1.1.0；详解见 [`docs/12-Agent架构与使用指南.md`](docs/12-Agent架构与使用指南.md)）**：

- **统一模型配置**：`sae.ai.profiles`（命名模型档案）+ `sae.ai.chat-profile`（选择生效档案）；默认档案来自 `.env` 的 `AI_BASE_URL/AI_API_KEY/SAE_AI_CHAT_MODEL/SAE_AI_EMBEDDING_MODEL`；换模型/换供应商只改配置不改代码；启动校验（未知档案名启动失败、REAL 缺项 WARN 列出缺项、打印配置摘要且绝不打印 Key）。
- **ReAct 执行循环**：`POST /api/agent/chat` → 202 `{sessionId, runId}` → 后台线程池执行「组装提示词 → 调模型输出 JSON 决策（`tool_call` 或 `final`）→ 执行工具 → 观察回填 → 再决策」；单次运行最多 `max-steps`（默认 6）次工具调用 + 1 次收尾；非法输出修复重试 1 次；工具失败/传参错转成观察让模型自纠；超时（20s/工具）、取消（`POST /runs/{id}/cancel`）、重启恢复（启动把残留 PENDING/RUNNING 标 FAILED `SAE-AGENT-4004`）；错误码映射 `SAE-AI-4001…4005` / `SAE-AGENT-4003/5000`。
- **工具注册与调用**：实现 `AgentTool` 的 Spring Bean 自动注册（启动校验名称/说明/参数 schema），`GET /api/agent/tools` 即目录；参数校验（必填/类型/枚举）、独立线程池+超时、异常兜底、结果截断。四个真实工具：`kb_search`（`RetrievalPort`→混合检索+RRF+拒答，真实查库）、`clause_interpret`（`InterpretPort`→F2 解读）、`rule_lookup`（`RuleQueryPort`→已发布规则，不产分值）、`ledger_stats`（`LedgerStatsPort`→真实台账统计）。工具以“发起用户”身份执行（SecurityContext 跨线程复制），权限口径与接口一致。
- **会话记忆**：`agent_session` + `agent_message`（USER/ASSISTANT）；每轮提问落库，下一轮自动带入最近 8 条历史，支持指代追问（“那它对应什么规则？”）。
- **执行状态与持久化**：`agent_run`（6 态：PENDING/RUNNING/SUCCEEDED/FAILED/CANCELLED/MAX_STEPS、final_answer、error_code、step_count、total_tokens、model_id、prompt_version、cancel_requested、时间戳）+ `agent_step`（每步 thought/动作/工具名/参数 JSON/结果 JSON/成功标记/耗时/错误）；终态写审计 `AGENT_RUN_FINISHED`；每次模型调用写 `ai_call_log`（purpose=`AGENT_CHAT`、`agent-react@v1`、ref=AGENT_RUN）。
- **前端**：`/agent` 智能助手页（会话列表/新建、消息流、每条答复下方可折叠 ReAct 步骤、执行中状态条+取消、失败态 errorCode/errorMessage+重试、可用工具弹窗、项目下拉、示例问题）；菜单「智能助手」。
- **验证**：后端 583 测试（单元 390 + 集成 193，新增 agent 单测 71 + 集成 10：AgentIT 8/AgentMaxStepsIT 1/AgentDegradeIT 1）；前端 239 单测（22 文件）；`scripts/agent-smoke.mjs` 对运行中后端做端到端冒烟（REAL 真机 33 项全过）。

## 当前目录结构

```text
safety-eval-assistant/
├── README.md
├── CHANGELOG.md
├── compose.yaml             # 本地开发数据库（postgres: pgvector/pgvector:pg16）；M6 补后端/Nginx
├── .env.example             # 环境变量样例（真实 .env 永不入库；后端启动时自动读取）
├── docs/                    # 规划、需求、测试、错误码、免费与安全基线、演示数据规格
│   ├── adr/                 # ADR-0001…0015
│   ├── api/openapi.json     # OpenAPI 快照（CI contract 检查）
│   └── requirements/        # 原文说明（原文不入库）
├── backend/                 # Java 21 + Spring Boot 4.2.1 + Maven Wrapper
│   ├── pom.xml
│   ├── mvnw / mvnw.cmd / .mvn/wrapper/
│   └── src/main/java/com/sae/
│       ├── common/          # Problem Details、错误码、分页、If-Match、TraceId
│       ├── auth/            # 认证/会话/CSRF/RBAC/用户管理/字典
│       ├── project/         # 项目与企业档案
│       ├── audit/           # 审计写入与查询
│       ├── file/            # 上传校验、sha256 落盘、鉴权下载
│       ├── batch/           # job/job_item、租约/重试/取消、JobHandler SPI 与 worker
│       ├── kb/              # 标准题录/版本/条款/切片、解析、发布校验、停用/替代；检索只读端口
│       ├── rule/            # 评分规则 CRUD、版本发布、Excel 模板与导入；关联规则只读端口
│       ├── demo/            # 合成演示数据一键导入（ADMIN），导入后自动提交 KB_INDEX
│       ├── ai/              # AiGateway 端口、Stub / OpenAI 兼容适配、F1 重排提示词与模板、ai_call_log 与调用记录接口
│       ├── agent/           # M8 Agent 核心：domain(ReAct/工具模型) app(循环/执行器/校验/编解码) tools(4 个工具) infra(仓储/配置) api(7 端点)
│       ├── retrieval/       # 混合检索（关键词+向量+RRF）、证据阈值与拒答、降级、KB_INDEX 索引任务、索引状态（M9 起不含反馈/测试台）
│       ├── interpret/       # F2 条款解读（QuoteChecker 引用校验、通用版提示；M9 起仅保留 POST /api/ai/clause-interpret）
│       ├── issue/  ledger/  remediation/   # F3 问题单与规则引擎、复核台账、F4 单条/批量整改
│   └── src/main/resources/db/migration/   # Flyway V1–V17（V17 = agent_session/message/run/step + AGENT_CHAT）
│   └── src/main/resources/db/demo/        # 合成演示数据 SQL（demo-data.sql）
│   └── src/main/resources/prompts/        # 提示词模板（f1-match/v1.md）
│   └── src/main/resources/retrieval/      # 检索术语表 glossary.txt
│   └── src/test/...         # 单元/架构/OpenAPI 快照 + Testcontainers 集成测试（共 578 个；黄金集评测 RetrievalEvalIT / IssueEvalIT）
├── frontend/                # Vue 3 + TS + Vite + Element Plus
│   ├── package.json / vite.config.ts / tsconfig.json / eslint.config.js
│   └── src/{api,stores,layouts,views,components,utils,types,styles,router}
│       ├── views/AgentView.vue          # ★ 智能工作台（/agent：Agent 对话 + 业务概览 + 模块入口）
│       ├── views/SystemAdminView.vue    # ★ 系统管理（/admin：用户管理 / AI 调用记录 / 审计日志）
│       └── components/kb/IndexManageDialog.vue # 知识库页索引管理弹窗（ADMIN）
├── scripts/check-env.sh     # 环境自检（JDK21/Node/Docker/Git）
└── .github/workflows/ci.yml # CI：backend / frontend / contract
```

## Docker 一键部署（M7 起，容器化三件套）

```bash
cp .env.example .env        # 必填 SAE_ADMIN_USERNAME / SAE_ADMIN_INITIAL_PASSWORD（首次登录强制改密）
docker compose up -d --build   # postgres + backend + frontend（Nginx），首次约 5–15 分钟
# 打开 http://localhost
```

- 初始管理员：`admin`（来自 `.env` 的 `SAE_ADMIN_USERNAME`）+ `SAE_ADMIN_INITIAL_PASSWORD`，首次登录强制改密；**登录后请从 `.env` 删除该密码**。
- 演示数据：管理员登录 →「知识库」→「导入演示数据」（或 `POST /api/admin/demo/import`，幂等）；导入后自动提交 `KB_INDEX` 向量索引任务，在「智能助手」页即可提问（索引状态可在「知识库 → 索引管理」查看与重建）。
- 详情（升级/排错/停止与数据保留）：[`docs/ops/部署运行手册.md`](docs/ops/部署运行手册.md)；备份与恢复演练：[`docs/ops/restore-drill.md`](docs/ops/restore-drill.md)。
- 仅本地开发（后端/前端在宿主机跑）仍用 `docker compose up -d postgres`（见下文「快速开始」）。

## 快速开始（本地运行）

前置：Docker Desktop 已启动并显示 `Engine running`；本机 JDK 21（`D:/Java/jdk21`）、Node 22。

```bash
# 0) 后端需要 JDK 21（本机默认 java 是 1.8，先临时指定）
export JAVA_HOME=D:/Java/jdk21            # Git Bash；PowerShell 用 $env:JAVA_HOME="D:\Java\jdk21"
sh scripts/check-env.sh                   # 自检；Docker 守护进程必须运行中

# 1) 启动数据库（只起 postgres；数据卷 sae-pgdata 持久化）
docker compose up -d postgres

# 2) 生成本地配置（.env 已在 .gitignore；按需修改 SAE_ADMIN_INITIAL_PASSWORD 等）
cp .env.example .env

# 3) 启动后端（自动读取 .env；Flyway 建表；首次启动且无用户时创建初始管理员）
cd backend && ./mvnw spring-boot:run
# 或打包运行：./mvnw -B -DskipTests package && java -jar target/sae-backend-0.0.1-SNAPSHOT.jar

# 4) 另开一个终端启动前端（Vite 把 /api 代理到 http://localhost:8080）
cd frontend && npm ci && npm run dev      # 打开 http://localhost:5173

# 5) 登录
# 初始管理员：admin / ChangeMe#Init2026（来自 .env 的 SAE_ADMIN_INITIAL_PASSWORD）
# 首次登录会被强制改密（12–72 字节、至少 3 类字符、不等于用户名、非常见弱口令）

# 6) 准备演示数据（二选一）
#    a. 浏览器：以管理员登录后，进入左侧「知识库」→ 点击「导入演示数据」按钮；
#    b. 接口：POST /api/admin/demo/import（ADMIN + CSRF；可重复调用，幂等）
#    导入后「知识库」可见《陆上风电评估演示标准（合成）》44 条已发布条款（标“未官方核验”），
#    「规则库」可见 R-FIRE-001 / R-FIRE-002 / R-STEP-001 三条已发布规则，
#    「项目」可见 示范陆上风电场（合成） / SYN-WIND-001。
#    评估员账号可用管理员在 POST /api/admin/users 创建（角色 ASSESSOR），用于验证“只读已发布数据”。
```

> 初始管理员只在“库中没有任何用户”时创建一次；创建后建议删掉 `.env` 里的 `SAE_ADMIN_INITIAL_PASSWORD`。
> 演示数据导入（或发布标准）后会自动提交 `KB_INDEX` 向量索引任务，在「知识库 → 索引管理」（ADMIN）或 `GET /api/jobs` 可见；索引完成后即可在「智能助手」页提问（例如：`风机机舱里的灭火器压力表看着不正常，平时也没人检查` → Agent 调用 `kb_search` 命中 `SYN-LXFD-04-001 风机机舱灭火器配置与检查`，并可按需继续调用 `rule_lookup`/`clause_interpret`；库外问题如实说明无依据）。默认 `SAE_AI_MODE=STUB` 零成本离线可跑；要用真实模型时把 `.env` 切到 `SAE_AI_MODE=REAL` 并填 `AI_BASE_URL`/`AI_API_KEY`/`SAE_AI_CHAT_MODEL`/`SAE_AI_EMBEDDING_MODEL`（1024 维），未配置或调用失败时自动降级并在页面/响应中标注原因。
> 登录后默认进入 `/agent`「智能助手」工作台：上方是真实业务概览（台账已确认/扣分合计/待人工核定/证据待补/待办问题单）与 Agent 做不了的业务快捷入口（问题单、复核台账、批量整改、知识库、规则库[ADMIN]、项目、系统管理[ADMIN]）；对话中可展开每轮 ReAct 步骤。旧地址 `/match`、`/interpret`、`/workbench` 自动跳转 `/agent`，`/kb/retrieval-test` 自动跳转 `/kb`。
> 接口文档（本地）：<http://localhost:8080/swagger-ui.html>（生产不暴露，M7 由 Nginx 不反代）。
> 当前页面（v1.2.0，共 8 个菜单）：**智能助手** `/agent`（默认首页）、**项目** `/projects`、**问题单** `/issues`、**复核台账** `/ledger`、**批量整改** `/remediations/batch`、**知识库** `/kb`（含 `/kb/:docId`、`/kb/versions/:versionId/review`、「索引管理」弹窗）、**规则库** `/rules`（ADMIN）、**系统管理** `/admin`（ADMIN：用户管理 / AI 调用记录 / 审计日志）。
> 其他路由：`/issues/:id`、`/remediations/:id`、`/login`、`/403`、`/404`。旧页面 `/workbench`、`/match`、`/interpret` 已于 v1.2.0 下线并重定向到 `/agent`，`/kb/retrieval-test` 重定向到 `/kb`（详见 `docs/13-M9清理与生产化记录.md`）。

## 测试与校验

```bash
# 后端：单元测试 + ArchUnit + OpenAPI 快照 + Testcontainers 集成测试（需要 Docker）
cd backend && ./mvnw -B verify
# 只跑部分测试：./mvnw -B -Dtest='KbParseIT,KbPublishIT,RuleIT,RuleImportIT' test

# 前端：ESLint + 类型检查 + Vitest 单测 + 生产构建
cd frontend && npm run lint && npm run typecheck && npm run test:unit && npm run build

# 改了接口后更新 OpenAPI 快照（提交 docs/api/openapi.json）
cd backend && ./mvnw -B -Dtest=OpenApiSnapshotTest -Dopenapi.write=true test
```

2026-12-31 本地结果（M9，统一入口清理与生产化 / v1.2.0）：后端 **578 个测试全绿**（Surefire 390 + Failsafe 188；较 M8 减少 5 个，均为被下线接口直接相关用例：`RetrievalFeedbackIT` 3、`InterpretIT` 笔记 1、`RetrievalIT` `/test` 1；ArchUnit 21 条；OpenAPI 快照 82 paths / 99 operations）；前端 **214 单测全绿**（21 文件；新增 `api/system.spec` 12、`utils/system.spec` 10、`utils/agent.spec` +4、`utils/kb.spec` +1，重写 `api/retrieval.spec` 5，删除 3 个旧 spec），lint 0 错 / typecheck 0 错 / build 通过；打包 jar + 本地库 + 真实模型（通义系 MaaS，REAL 模式）真机冒烟 **30 项全过**：旧端点 404 ×5、保留的 `/api/retrieval/search` 正常、Agent 检索+规则（`kb_search → rule_lookup`，答复引用 `SYN-LXFD-04-001` 与 `R-FIRE-001` 扣 1 分/上限 2 分）、规则查询、结构化解读（要求点/核查/常见问题）、台账统计（4 项真实数字）、`/admin` 数据源（用户 2 人、审计日志、`AGENT_CHAT` 调用与详情摘录）。详见 `docs/13-M9清理与生产化记录.md`。
2026-12-31 本地结果（M8，Agent 化改造 / v1.1.0）：后端 **583 个测试全绿**（Surefire 390 + Failsafe 193；新增 agent 域/应用层单测 71、`AgentIT` 8、`AgentMaxStepsIT` 1、`AgentDegradeIT` 1、ai 层 `AiProfilesTest` 14 / `AiStubAgentChatPolicyTest` 30 / `AgentChatGatewayIT` 4 等；ArchUnit 21 条）；前端 **239 单测全绿**（22 文件）；**真实模型真机冒烟 33 项全过**（你的 MaaS：`qwen-flash-2025-07-28` + `qwen3.7-text-embedding-flash`）：工具目录 4 个 → 灭火器问题 ReAct（`kb_search` 命中 `SYN-LXFD-04-001`，模型自主追加 `rule_lookup`，`clause_interpret` 传参错误被工具优雅拒绝后纠错 → final，约 7s/8.3k tokens）→ 同会话追问规则（`R-FIRE-001`，亦验证了上游 429 限流时运行正确失败为 `SAE-AI-4002` 且退避重试成功）→ 解读路径（`kb_search → clause_interpret`）→ 台账统计（`ledger_stats`，扣分合计 0）→ 库外问题如实说无依据 → 会话/运行/步骤/`ai_call_log(AGENT_CHAT)` 全部落库且不泄露密钥。
2026-12-31 本地结果（M6）：后端 **447 个测试全绿**（Surefire 268 + Failsafe 179；新增 `BatchFileParserTest`、`RemediationRowValidatorTest`、`RemediationBatchIT` 6 用例——5 行文件含 2 错误行的预览/提交/PARTIAL/幂等/错误报告/修正重传/行级重试全链路，跑在 Testcontainers 真实 PostgreSQL + POI 生成的 xlsx 上；ArchUnit 扩至 21 条）；前端 **215 个单测全绿**（20 个测试文件），lint/typecheck/build 通过。批量链路（预览→提交→PARTIAL→行级重试→错误报告）由 `RemediationBatchIT` 以真实 HTTP + 真实数据库端到端覆盖；STUB 模式下 50 行批量远低于 5 分钟（AC-11 的真实模型口径待 Key）。
2026-12-31 本地结果（M5，MVP 完成）：后端 **427 个测试全绿**（Surefire 254 + Failsafe 173，含 `RuleCalculatorTest` 9、`NormalizedComposerTest` 5、`IssueStateMachineTest` 2、`IssueIT` 6、`IssueEvalIT` 2（黄金集 deduction 30 + noFabrication 10）、`LedgerIT` 6、`LedgerExportLimitIT` 1、`CellSanitizerTest` 3、`RemediationIT` 11、`RemediationDegradeIT` 1、`RemediationDocxWriterTest` 3；ArchUnit 20 条）；前端 **194 个单测全绿**（18 个测试文件），lint/typecheck/build 通过；打包 jar + 本地库真实进程冒烟 **43 项**全过（创建问题单 → 抽取不编造 → 部分追问补齐自动重算 → 挂条款/规则 → `R-FIRE-001` 2 具=2 分计算式可追溯 → 提交复核 → 确认入台账 + 幂等重放 → 台账统计 → 整改生成/docx 导出/编辑 v2 → 复制清空 → 作废后合计扣除 → 时间轴 → 越权 404）；`IssueEvalIT` 黄金集扣分子集一致率 100%。
2026-12-31 本地结果（M3）：后端 **352 个测试全绿**（Surefire 单元/架构/OpenAPI 快照 213 + Failsafe 集成测试 139，全部集成测试跑在 Testcontainers 的真实 PostgreSQL 16 + pgvector 上；新增 `AiStubPolicyTest` 17、`AiProviderAdapterTest` 19（JDK HttpServer 假 OpenAI 兼容服务，覆盖超时/限流/输出非法/修复重试/缺配置）、`AiCallLogIT` 8、`QueryNormalizerTest` 10、`RrfFusionTest` 6、`EvidenceJudgeTest` 10、`SearchRequestParserTest` 7、`RuleSummaryFormatterTest` 4、`RetrievalIT` 10、`RetrievalIndexIT` 3、`RetrievalDegradeIT` 2、`RetrievalFeedbackIT` 3、`RetrievalEvalIT` 1（黄金集 105 条）、`EvalMetricsTest` 18、`GoldenSetTest` 15；ArchUnit 16 条）；前端 **121 个单测全绿**（12 个测试文件，含 `utils/retrieval.spec.ts` 22、`api/retrieval.spec.ts` 10），lint/typecheck/build 通过；另用打包 jar + 本地库做过 **50 步** 真实进程冒烟（演示导入 → `KB_INDEX` 重建 → `/status` → 灭火器问题命中 `SYN-LXFD-04-001` 且引文/锚点/规则回链完整 → 精确条款号查询 → 库外拒答与 `aiCallId` 留痕 → 入参校验/过滤 → 注入样本 `INJECTION_SUSPECTED` 且无分值字段 → `/test` rawScores → 反馈 → AI 调用记录 → 评估员权限 403）。黄金集 STUB 管线版指标见 `docs/eval/reports/20261231-1015-stub-chat-v0.md`（六项全达标）。
2026-12-30 本地结果（M2）：后端 217 个测试全绿、前端 89 个单测全绿、70 步真实进程冒烟通过（详见 `docs/08-M2验收记录.md`）。

## 注意事项

1. 系统 `JAVA_HOME` 仍指向 Java 8（我没有擅自改，避免影响你其他项目）；跑后端前按上面临时设置即可。
2. **不要在聊天/仓库里放 API Key、GitHub Token、真实内部标准全文**；真实模型 Key 只放本机 `.env`（M3 才需要）。
3. 本机 DNS 可能把 `github.com` 解析到不可达 IP；我已用本地隧道完成推送。你自己 `git pull/push` 若超时，可在 `hosts` 加一行 `20.205.243.166 github.com`（需管理员权限），或告诉我来加。

## 许可

个人练习项目，暂未声明开源许可证；如需引用或复用请先联系作者。项目所用第三方软件/依赖的许可与费用清单见 [`docs/06-免费与安全基线.md`](docs/06-免费与安全基线.md)。
