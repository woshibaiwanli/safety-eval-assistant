package com.sae.interpret.api;

import com.sae.interpret.api.dto.InterpretRequest;
import com.sae.interpret.api.dto.InterpretResponse;

/**
 * 条款解读只读端口（M8 Agent 化）：供 agent 模块的 clause_interpret 工具复用 F2 真实解读能力。
 * 以调用方（当前登录用户）身份执行并写 ai_call_log（purpose=F2_INTERPRET）。
 */
public interface InterpretPort {

    /** 与 `POST /api/ai/clause-interpret` 同一逻辑（返回七区块结构化解读 + AI 信封）。 */
    InterpretResponse interpret(InterpretRequest request);
}
