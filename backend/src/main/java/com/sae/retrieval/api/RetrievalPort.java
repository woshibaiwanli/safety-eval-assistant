package com.sae.retrieval.api;

import com.sae.retrieval.api.dto.SearchResponse;
import java.util.Map;

/**
 * 检索模块只读端口（M8 Agent 化）：供 agent 模块的 kb_search 工具复用真实的混合检索/F1 匹配能力。
 *
 * <p>入参与 `POST /api/retrieval/search` 的请求体一致：{@code {"query":…, "topK"?, "projectId"?,
 * "libraryIds"?, "filters"?}}；以调用方（当前登录用户）身份执行并写 retrieval_log / ai_call_log。</p>
 */
public interface RetrievalPort {

    /** 执行一次 F1 混合检索（真实查库 + 真实模型/Stub 调用），入参校验/拒答/降级口径与检索接口完全一致。 */
    SearchResponse search(Map<String, Object> body);
}
