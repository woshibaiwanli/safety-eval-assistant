# 变更记录（CHANGELOG）

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)；版本对应里程碑标签（`v0.0.1-m0`、`v0.1.0-m1` … `v1.0.0`）。

## [Unreleased]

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
