package com.sae.agent.tools;

import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.AgentToolException;
import com.sae.agent.domain.ToolParameter;
import com.sae.ai.api.AiEnvelope;
import com.sae.retrieval.api.RetrievalPort;
import com.sae.retrieval.api.dto.SearchItem;
import com.sae.retrieval.api.dto.SearchResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 工具 kb_search：在已发布标准库中做知识库检索（复用 M3 混合检索 + F1 匹配的真实能力，以当前登录用户身份执行）。
 *
 * <p>入参：query（必填，2..500 字）、topK（可选，1..8，缺省由检索服务默认 5；本工具最多返回 5 条）。
 * 结果仅来自检索响应（不编造）：aiStatus / insufficientReason / items（clauseId、clauseNo、title、standardNo、
 * versionLabel、effectStatus、relevance、confidence、matchReason、score、quote≤300 字）/ note。</p>
 */
@Component
public class KbSearchTool implements AgentTool {

    static final String NAME = "kb_search";
    static final String NOTE = "AI 匹配草案，需人工复核";
    private static final int MAX_ITEMS = 5;
    private static final int QUERY_MIN = 2;
    private static final int QUERY_MAX = 500;
    private static final int TOP_K_MIN = 1;
    private static final int TOP_K_MAX = 8;
    private static final int QUOTE_MAX = 300;
    private static final int TITLE_MAX = 60;
    private static final int MATCH_REASON_MAX = 120;

    private final RetrievalPort retrievalPort;

    public KbSearchTool(RetrievalPort retrievalPort) {
        this.retrievalPort = retrievalPort;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "在已发布标准库中检索与问题最相关的条款（真实混合检索 + AI 匹配草案）。"
                + "返回 aiStatus（GENERATED_DRAFT / INSUFFICIENT_EVIDENCE / NOT_GENERATED）、insufficientReason，"
                + "以及最多 5 条 items（clauseId、clauseNo、title、standardNo、versionLabel、effectStatus、"
                + "relevance、confidence、matchReason、score、quote 摘录）；aiStatus=INSUFFICIENT_EVIDENCE 表示库内没有足够依据。";
    }

    @Override
    public List<ToolParameter> parameters() {
        return List.of(
                ToolParameter.str("query", true, "检索问题或关键词（2–500 字）"),
                ToolParameter.integer("topK", false, "返回条数（1–8，缺省 5）"));
    }

    @Override
    public Object execute(Map<String, Object> arguments) {
        String query = arguments.get("query") instanceof String text ? text.strip() : "";
        if (query.length() < QUERY_MIN || query.length() > QUERY_MAX) {
            throw new AgentToolException("参数 query 长度须在 2–500 个字符之间");
        }
        Integer topK = null;
        Object topKRaw = arguments.get("topK");
        if (topKRaw instanceof Number number) {
            topK = number.intValue();
            if (topK < TOP_K_MIN || topK > TOP_K_MAX) {
                throw new AgentToolException("参数 topK 取值范围为 1–8");
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query);
        if (topK != null) {
            body.put("topK", topK);
        }

        SearchResponse response = retrievalPort.search(body);
        if (response == null) {
            throw new AgentToolException("知识库检索未返回结果");
        }

        String aiStatus = "NOT_GENERATED";
        if (response.ai() != null && response.ai().aiStatus() != null) {
            aiStatus = response.ai().aiStatus().name();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("aiStatus", aiStatus);
        result.put("insufficientReason", response.insufficientReason());

        List<Map<String, Object>> items = new ArrayList<>();
        if (response.items() != null) {
            for (SearchItem item : response.items()) {
                if (items.size() >= MAX_ITEMS) {
                    break;
                }
                if (item == null) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("clauseId", item.clauseId());
                row.put("clauseNo", item.clauseNo());
                row.put("title", ToolResultBudget.clip(item.title(), TITLE_MAX));
                row.put("standardNo", item.standardNo());
                row.put("versionLabel", item.versionLabel());
                row.put("effectStatus", item.effectStatus());
                row.put("relevance", item.relevance());
                row.put("confidence", item.confidence());
                row.put("matchReason", ToolResultBudget.clip(item.matchReason(), MATCH_REASON_MAX));
                row.put("score", item.score());
                row.put("quote", ToolResultBudget.clip(item.quote(), QUOTE_MAX));
                items.add(row);
            }
        }
        result.put("items", items);
        result.put("note", NOTE);
        return result;
    }
}
