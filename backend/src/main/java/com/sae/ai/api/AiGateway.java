package com.sae.ai.api;

/**
 * AI 网关端口（ai 模块对外唯一入口）：只做单次模型/向量调用、缓存、预算护栏与 ai_call_log 留痕；
 * 不查业务库、不做业务判定；入参自带全部上下文。实现：Stub（默认，零成本确定性）与 OpenAI 兼容适配（REAL）。
 */
public interface AiGateway {

    /** 当前生效的向量模型 id（写入 standard_version.embedding_model_id 与 kb_chunk_embedding.embedding_model_id）。 */
    String embeddingModelId();

    /** 当前生效的对话模型 id。 */
    String chatModelId();

    /** 当前运行模式：STUB / REAL。 */
    String mode();

    /** 每日调用次数上限（<=0 表示不限；M6 批量整改预算预检用）。 */
    int dailyCallLimit();

    /** 今日已消耗的 AI 调用次数（进程内按日计数，与预算护栏同一口径）。 */
    long usedCallsToday();

    /**
     * 向量化（单次 ≤32 条）。失败抛 {@link AiUnavailableException}（reason 为 EMBEDDING_UNAVAILABLE / AI_TIMEOUT / ...）。
     * 成功写 ai_call_log（purpose=EMBED_DOC/EMBED_QUERY）。
     */
    EmbedResult embed(EmbedCommand command);

    /**
     * F1 重排与匹配说明（≤8 条候选）。任何模型侧失败都不抛异常，而是返回 succeeded=false + degradeReason，
     * 由检索层降级为 NOT_GENERATED（候选仍返回）；同样写 ai_call_log（purpose=F1_MATCH）。
     */
    F1RerankResult rerankF1(F1RerankCommand command);

    /**
     * F2 条款解读（单条条款 + 可选档案/规则摘要/补充说明 → 结构化解读 JSON）。
     * 与 rerankF1 同套路：缓存（同版本条款 + 同档案）→ 预算护栏 → 失败不抛（返回 succeeded=false + degradeReason）；
     * json 为模型原始输出，解析/Schema/引用校验由 interpret 模块做；写 ai_call_log（purpose=F2_INTERPRET）。
     */
    F2InterpretResult interpretF2(F2InterpretCommand command);

    /**
     * F3 六要素抽取（"宁缺勿编"：只抽取输入中明确出现的内容，模糊词转追问，绝不编造日期/编号/型号/条款/分值）。
     * 任何模型侧失败都不抛异常，而是返回 succeeded=false + degradeReason；写 ai_call_log（purpose=F3_EXTRACT）；
     * 对 inputText 做注入扫描，命中加 INJECTION_SUSPECTED 告警。
     */
    F3ExtractResult extractF3(F3ExtractCommand command);

    /**
     * F4-1 单条整改生成（纠正/预防/附加措施；不得降低标准、不得编造法规；无档案 owner=【待确认责任部门】）。
     * 任何模型侧失败都不抛异常，而是返回 succeeded=false + degradeReason；写 ai_call_log（purpose=F4_SINGLE）；
     * 对 defect 做注入扫描，命中加 INJECTION_SUSPECTED 告警。
     */
    F4RemediateResult remediateF4(F4RemediateCommand command);

    /**
     * Agent ReAct 循环的多轮 JSON 对话（M8；不缓存，对话有状态）。预算护栏同其它方法；
     * 对最后一条 user 消息做注入扫描（命中加 INJECTION_SUSPECTED 告警但不阻断）；
     * 任何模型侧失败都不抛异常，而是返回 succeeded=false + degradeReason；写 ai_call_log（purpose=AGENT_CHAT）。
     * messages 为空 / 超过 30 条 / 任一 content 空白 → IllegalArgumentException。
     */
    AgentChatResult agentChat(AgentChatCommand command);

    /** 未调用模型但需落一条 ai_call_log（如阈值拒答/前置拒绝），status=REJECTED_INSUFFICIENT_EVIDENCE，返回 aiCallId。 */
    String recordSkipped(AiPurpose purpose, Long actorId, String requestExcerpt, String reason);
}
