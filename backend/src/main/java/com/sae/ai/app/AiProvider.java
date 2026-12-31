package com.sae.ai.app;

import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.api.F2InterpretResult;
import com.sae.ai.api.F3ExtractCommand;
import com.sae.ai.api.F3ExtractResult;
import com.sae.ai.api.F4RemediateCommand;
import com.sae.ai.api.F4RemediateResult;

/**
 * 模型适配端口（内部 SPI，只在 ai 模块内使用；对外唯一入口是 {@code com.sae.ai.api.AiGateway}）。
 *
 * <p>实现：STUB（{@code StubAiProvider}，确定性零成本）与 REAL（{@code OpenAiCompatibleAiProvider}，OpenAI 兼容接口）。
 * 实现只负责单次调用与输出校验/修复，不写 ai_call_log、不做缓存与预算（这些由 {@code AiInvocationService} 统一处理）。</p>
 */
public interface AiProvider {

    /** 运行模式：STUB / REAL。 */
    String mode();

    /** 当前生效的向量模型 id。 */
    String embeddingModelId();

    /** 当前生效的对话模型 id。 */
    String chatModelId();

    /** 向量化；失败抛 {@code AiUnavailableException}。返回结果 aiCallId 为 null，由调用方写日志后填上。 */
    EmbedResult embed(EmbedCommand command);

    /** F1 重排；失败抛 {@code AiUnavailableException}（由调用方转成 succeeded=false 并留痕）。 */
    F1RerankResult rerankF1(F1RerankCommand command);

    /** F2 条款解读；失败抛 {@code AiUnavailableException}（由调用方转成 succeeded=false 并留痕）。返回 json 为模型原始输出。 */
    F2InterpretResult interpretF2(F2InterpretCommand command);
    /** F3 六要素抽取；失败抛 {@code AiUnavailableException}（由调用方转成 succeeded=false 并留痕）。 */
    F3ExtractResult extractF3(F3ExtractCommand command);

    /** F4-1 单条整改生成；失败抛 {@code AiUnavailableException}（由调用方转成 succeeded=false 并留痕）。 */
    F4RemediateResult remediateF4(F4RemediateCommand command);

    /** Agent 多轮 JSON 对话（M8）；失败抛 {@code AiUnavailableException}（由调用方转成 succeeded=false 并留痕）。 */
    AgentChatResult agentChat(AgentChatCommand command);
}
