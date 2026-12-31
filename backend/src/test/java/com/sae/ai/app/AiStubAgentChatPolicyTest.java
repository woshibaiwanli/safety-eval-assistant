package com.sae.ai.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.ChatTurn;
import com.sae.ai.infra.AiProperties;
import com.sae.ai.infra.StubAiProvider;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * StubAgentChatPolicy 单测（m8-spec §2.3）：首轮工具选择（kb_search / ledger_stats / clause_interpret）、
 * 观察阶段（kb_search → clause_interpret / rule_lookup / final）、forceFinal 与“多步”测试分支、
 * final.answer 五类拼装（含条款号/规则编码/台账数字/错误摘要）与 JSON 合法性、确定性、≤400 字截断。
 */
class AiStubAgentChatPolicyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String SYSTEM_PROMPT = "你是安全评估助手，只能使用给定工具，每次只输出一个严格 JSON。";
    private static final String KB_SEARCH_DECISION =
            "{\"thought\":\"先检索相关条款\",\"action\":\"tool_call\",\"tool\":\"kb_search\","
                    + "\"arguments\":{\"query\":\"检索关键词\"}}";
    private static final String INTERPRET_DECISION =
            "{\"thought\":\"继续解读条款\",\"action\":\"tool_call\",\"tool\":\"clause_interpret\","
                    + "\"arguments\":{\"clauseId\":\"5\"}}";

    // ------------------------------------------------------------------ 测试数据

    private static String kbDraftObservation() {
        return "{\"aiStatus\":\"GENERATED_DRAFT\",\"insufficientReason\":null,\"items\":["
                + "{\"clauseId\":\"5\",\"clauseNo\":\"SYN-LXFD-04-001\",\"title\":\"风机机舱灭火器配置与检查\","
                + "\"standardNo\":\"SYN-LXFD-2026\",\"versionLabel\":\"2026 版\",\"effectStatus\":\"EFFECTIVE\","
                + "\"relevance\":\"STRONG\",\"confidence\":\"HIGH\",\"matchReason\":\"命中关键词：灭火器、压力表\","
                + "\"score\":0.92,\"quote\":\"每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器\"},"
                + "{\"clauseId\":\"6\",\"clauseNo\":\"SYN-LXFD-04-002\",\"title\":\"灭火器检查周期\","
                + "\"standardNo\":\"SYN-LXFD-2026\",\"versionLabel\":\"2026 版\",\"relevance\":\"WEAK\","
                + "\"confidence\":\"LOW\",\"matchReason\":\"\",\"score\":0.41,\"quote\":\"场站应明确检查周期\"}],"
                + "\"note\":\"AI 匹配草案，需人工复核\"}";
    }

    private static String kbInsufficientObservation() {
        return "{\"aiStatus\":\"INSUFFICIENT_EVIDENCE\",\"insufficientReason\":\"标准库中未检索到与“煤矿瓦斯抽采”相关的已发布条款\","
                + "\"items\":[],\"note\":\"AI 匹配草案，需人工复核\"}";
    }

    private static String interpretObservation() {
        return "{\"aiStatus\":\"GENERATED_DRAFT\",\"genericVersion\":false,"
                + "\"applicableScope\":\"本条款适用于陆上风电场所机舱消防器材配置与检查\","
                + "\"requirementPoints\":["
                + "{\"text\":\"要求点1：机舱内配置不少于两具灭火器\",\"sourceLabel\":\"ORIGINAL\",\"quote\":\"机舱内应配置不少于两具手提式干粉灭火器\"},"
                + "{\"text\":\"要求点2：固定在便于取用的位置\",\"sourceLabel\":\"ORIGINAL\",\"quote\":\"固定在便于取用的位置\"},"
                + "{\"text\":\"要求点3：明确检查周期\",\"sourceLabel\":\"ORIGINAL\",\"quote\":\"场站应明确灭火器的检查周期\"},"
                + "{\"text\":\"要求点4：这一条超过前三条不应出现\",\"sourceLabel\":\"ORIGINAL\",\"quote\":\"略\"}],"
                + "\"checklist\":[{\"type\":\"DOCUMENT\",\"object\":\"制度与台账\",\"action\":\"查阅\",\"evidence\":\"记录\"},"
                + "{\"type\":\"SITE\",\"object\":\"现场\",\"action\":\"查看\",\"evidence\":\"照片\"},"
                + "{\"type\":\"DOCUMENT\",\"object\":\"记录\",\"action\":\"抽查\",\"evidence\":\"台账\"}],"
                + "\"commonIssues\":[],\"responsibilities\":[],\"uncertainties\":[],\"note\":\"AI 解读草案，需人工复核\"}";
    }

    private static String ruleLookupObservation() {
        return "{\"rules\":[{\"ruleCode\":\"R-FIRE-001\",\"ruleVersion\":\"v1\",\"title\":\"灭火器未按要求检查或失效\","
                + "\"level\":\"一般\",\"summary\":\"未按要求检查或失效的按固定分 5 分扣分\"}],"
                + "\"note\":\"规则仅展示，分值由规则引擎在问题单/台账中计算，本工具不产出分值\"}";
    }

    private static String ledgerStatsObservation() {
        return "{\"projectId\":\"5\",\"confirmedCount\":3,\"voidedCount\":1,\"totalDeduction\":12.5,"
                + "\"totalDeductionIncludingVoided\":17.5,\"pendingManualCount\":2,\"pendingEvidenceCount\":4,"
                + "\"byType\":[],\"bySeverity\":[],\"byClause\":[]}";
    }

    private static ChatTurn user(String content) {
        return new ChatTurn("user", content);
    }

    private static ChatTurn assistant(String content) {
        return new ChatTurn("assistant", content);
    }

    private static ChatTurn system() {
        return new ChatTurn("system", SYSTEM_PROMPT);
    }

    private static ChatTurn question(String q) {
        return user("用户问题：" + q);
    }

    private static ChatTurn obs(int step, String tool, String json) {
        return user("观察(第" + step + "步 " + tool + "): " + json);
    }

    private static ChatTurn forceFinalMessage(int maxSteps) {
        return user("系统提示：已达最大工具调用次数（" + maxSteps + "），请立即基于以上观察输出 final 决策，不要再调用工具。");
    }

    private static AgentChatCommand command(List<ChatTurn> messages) {
        return new AgentChatCommand(messages, 1200, 1L, "AGENT_RUN", "1");
    }

    private static AgentChatCommand firstTurn(String q) {
        return command(List.of(system(), question(q)));
    }

    private static JsonNode decideNode(AgentChatCommand command) {
        String json = StubAgentChatPolicy.decide(command);
        assertThat(json).isNotBlank();
        JsonNode root = MAPPER.readTree(json);
        assertThat(root.isObject()).isTrue();
        assertThat(root.path("thought").isString()).isTrue();
        assertThat(root.path("thought").asString()).isNotBlank();
        return root;
    }

    private static void assertToolCall(JsonNode root, String tool) {
        assertThat(root.path("action").asString()).isEqualTo("tool_call");
        assertThat(root.path("tool").asString()).isEqualTo(tool);
        assertThat(root.path("arguments").isObject()).isTrue();
    }

    private static String assertFinal(JsonNode root) {
        assertThat(root.path("action").asString()).isEqualTo("final");
        assertThat(root.path("answer").isString()).isTrue();
        String answer = root.path("answer").asString();
        assertThat(answer).isNotBlank();
        assertThat(answer.length()).isLessThanOrEqualTo(400);
        return answer;
    }

    // ------------------------------------------------------------------ 首轮工具选择

    @Test
    void defaultQuestionSearchesKnowledgeBaseWithFullQuery() {
        String q = "风机机舱里的灭火器压力表不正常，平时也没人检查，该怎么处理？";
        JsonNode root = decideNode(firstTurn(q));

        assertToolCall(root, "kb_search");
        assertThat(root.path("arguments").path("query").asString()).isEqualTo(q);
        assertThat(root.path("arguments").path("topK").isMissingNode()).isTrue();
    }

    @Test
    void longQuestionQueryIsClippedTo120Chars() {
        String q = "火".repeat(200);
        JsonNode root = decideNode(firstTurn(q));

        assertToolCall(root, "kb_search");
        assertThat(root.path("arguments").path("query").asString()).hasSize(120);
    }

    @Test
    void ledgerQuestionCallsLedgerStatsWithoutProjectId() {
        JsonNode root = decideNode(firstTurn("现在台账扣分合计是多少？"));

        assertToolCall(root, "ledger_stats");
        assertThat(root.path("arguments").isEmpty()).isTrue();
    }

    @Test
    void ledgerQuestionWithProjectIdPassesProjectId() {
        JsonNode colon = decideNode(firstTurn("项目ID：5 的台账统计情况如何？"));
        JsonNode space = decideNode(firstTurn("统计一下项目ID 12 的扣分合计"));

        assertToolCall(colon, "ledger_stats");
        assertThat(colon.path("arguments").path("projectId").asString()).isEqualTo("5");
        assertToolCall(space, "ledger_stats");
        assertThat(space.path("arguments").path("projectId").asString()).isEqualTo("12");
    }

    @Test
    void interpretWithSynClauseNoSearchesFirstWithTopK3() {
        JsonNode root = decideNode(firstTurn("解读 SYN-LXFD-04-001 的要求"));

        assertToolCall(root, "kb_search");
        assertThat(root.path("arguments").path("topK").asInt()).isEqualTo(3);
        assertThat(root.path("arguments").path("query").asString()).contains("SYN-LXFD-04-001");
    }

    @Test
    void interpretWithNumericClauseIdCallsClauseInterpretDirectly() {
        JsonNode root = decideNode(firstTurn("解读 12"));

        assertToolCall(root, "clause_interpret");
        assertThat(root.path("arguments").path("clauseId").asString()).isEqualTo("12");
        assertThat(root.path("arguments").size()).isEqualTo(1);
    }

    @Test
    void ruleQuestionSearchesFirstWith60CharQuery() {
        String q = "那它关联什么评分规则，扣分怎么算？";
        JsonNode root = decideNode(firstTurn(q));

        assertToolCall(root, "kb_search");
        assertThat(root.path("arguments").path("query").asString()).isEqualTo(q);
        assertThat(root.path("arguments").path("topK").isMissingNode()).isTrue();
    }

    @Test
    void clauseKeywordWithSynAlsoSearchesFirst() {
        JsonNode root = decideNode(firstTurn("SYN-LXFD-04-001 条款的具体要求是什么"));

        assertToolCall(root, "kb_search");
        assertThat(root.path("arguments").path("topK").asInt()).isEqualTo(3);
    }

    // ------------------------------------------------------------------ 观察阶段：继续调工具

    @Test
    void observationAfterKbSearchWithInterpretQuestionCallsClauseInterpret() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("解读 SYN-LXFD-04-001 的要求"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation())));

        JsonNode root = decideNode(cmd);

        assertToolCall(root, "clause_interpret");
        assertThat(root.path("arguments").path("clauseId").asString()).isEqualTo("5");
        assertThat(root.path("arguments").size()).isEqualTo(1);
    }

    @Test
    void observationAfterKbSearchWithRuleQuestionCallsRuleLookup() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("那它关联什么评分规则，扣分怎么算？"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation())));

        JsonNode root = decideNode(cmd);

        assertToolCall(root, "rule_lookup");
        assertThat(root.path("arguments").path("clauseId").asString()).isEqualTo("5");
    }

    @Test
    void observationAfterKbSearchDoesNotRepeatClauseInterpretIfAlreadyCalled() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("解读 SYN-LXFD-04-001 的要求"),
                assistant(KB_SEARCH_DECISION),
                assistant(INTERPRET_DECISION),
                obs(1, "kb_search", kbDraftObservation())));

        JsonNode root = decideNode(cmd);

        String answer = assertFinal(root);
        assertThat(answer).contains("SYN-LXFD-04-001");
    }

    @Test
    void observationAfterKbSearchWithoutClauseIdGoesToFinalNotToolCall() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("解读 SYN-LXFD-04-001 的要求"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbInsufficientObservation())));

        JsonNode root = decideNode(cmd);

        String answer = assertFinal(root);
        assertThat(answer).contains("未在已发布标准库中检索到足够可靠的依据");
    }

    @Test
    void observationAfterKbSearchForRuleWithoutClauseIdGoesToFinal() {
        String noItems = "{\"aiStatus\":\"GENERATED_DRAFT\",\"items\":[],\"note\":\"AI 匹配草案\"}";
        AgentChatCommand cmd = command(List.of(
                system(),
                question("这条款的评分规则怎么扣分？"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", noItems)));

        String answer = assertFinal(decideNode(cmd));
        assertThat(answer).contains("未在已发布标准库中检索到足够可靠的依据");
    }

    // ------------------------------------------------------------------ final.answer 拼装

    @Test
    void finalAfterKbSearchDraftContainsClauseStandardReasonAndCandidates() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("风机机舱里的灭火器压力表不正常，该怎么办？"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation())));

        JsonNode root = decideNode(cmd);
        String answer = assertFinal(root);

        assertThat(answer)
                .contains("根据已发布标准检索结果，最相关的条款是 SYN-LXFD-04-001《风机机舱灭火器配置与检查》（SYN-LXFD-2026 2026 版）")
                .contains("匹配理由：命中关键词：灭火器、压力表")
                .contains("以上为 AI 辅助生成的匹配草案，需评估员人工复核。")
                .contains("其他候选：SYN-LXFD-04-002");
    }

    @Test
    void finalAfterKbSearchWithoutMatchReasonOmitsReasonSentence() {
        String noReason = "{\"aiStatus\":\"GENERATED_DRAFT\",\"items\":[{\"clauseId\":\"5\","
                + "\"clauseNo\":\"SYN-LXFD-04-001\",\"title\":\"风机机舱灭火器配置与检查\",\"standardNo\":\"SYN-LXFD-2026\","
                + "\"versionLabel\":\"2026 版\",\"matchReason\":\"\"}]}";
        AgentChatCommand cmd = command(List.of(
                system(),
                question("灭火器压力表超压怎么办"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", noReason)));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer)
                .contains("SYN-LXFD-04-001《风机机舱灭火器配置与检查》（SYN-LXFD-2026 2026 版）。以上为 AI 辅助生成的匹配草案，需评估员人工复核。")
                .doesNotContain("匹配理由")
                .doesNotContain("其他候选");
    }

    @Test
    void finalAfterKbSearchInsufficientExplainsReason() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("煤矿瓦斯抽采达标评判怎么做？"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbInsufficientObservation())));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer)
                .contains("未在已发布标准库中检索到足够可靠的依据")
                .contains("标准库中未检索到与“煤矿瓦斯抽采”相关的已发布条款")
                .contains("建议补充关键词或上传并发布相关标准后再试");
    }

    @Test
    void finalAfterClauseInterpretContainsScopePointsAndChecklistTypes() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("解读 SYN-LXFD-04-001 的要求"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation()),
                assistant(INTERPRET_DECISION),
                obs(2, "clause_interpret", interpretObservation())));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer)
                .contains("条款解读：适用范围——")
                .contains("本条款适用于陆上风电场所机舱消防器材配置与检查")
                .contains("要求点：要求点1：机舱内配置不少于两具灭火器；要求点2：固定在便于取用的位置；要求点3：明确检查周期")
                .doesNotContain("要求点4")
                .contains("核查类型：DOCUMENT、SITE")
                .contains("以上解读为 AI 生成草案，需人工复核。");
    }

    @Test
    void finalAfterRuleLookupListsRuleCodeTitleAndNoDirectScore() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("那它关联什么评分规则，扣分怎么算？"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation()),
                assistant("{\"thought\":\"查询规则\",\"action\":\"tool_call\",\"tool\":\"rule_lookup\",\"arguments\":{\"clauseId\":\"5\"}}"),
                obs(2, "rule_lookup", ruleLookupObservation())));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer)
                .contains("该条款关联的已发布评分规则：R-FIRE-001《灭火器未按要求检查或失效》（未按要求检查或失效的按固定分 5 分扣分）")
                .contains("扣分由规则引擎结合问题单事实计算，本答复不直接给分。");
    }

    @Test
    void finalAfterRuleLookupWithEmptyRulesExplainsNoRule() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("这条款有什么规则"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation()),
                assistant("{\"thought\":\"查询规则\",\"action\":\"tool_call\",\"tool\":\"rule_lookup\",\"arguments\":{\"clauseId\":\"5\"}}"),
                obs(2, "rule_lookup", "{\"rules\":[],\"note\":\"该条款暂无关联评分规则，不自动给分\"}")));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer)
                .contains("该条款暂无关联评分规则，不自动给分，可在问题单中申请新增规则。");
    }

    @Test
    void finalAfterLedgerStatsContainsAllCounts() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("现在台账扣分合计是多少？"),
                assistant("{\"thought\":\"查询台账\",\"action\":\"tool_call\",\"tool\":\"ledger_stats\",\"arguments\":{}}"),
                obs(1, "ledger_stats", ledgerStatsObservation())));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer)
                .isEqualTo("当前台账统计：已确认 3 条，扣分合计 12.5 分，已作废 1 条（不计分），待人工核定 2 条，证据待补 4 条。");
    }

    @Test
    void errorObservationProducesErrorAnswer() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("现在台账扣分合计是多少？"),
                assistant("{\"thought\":\"查询台账\",\"action\":\"tool_call\",\"tool\":\"ledger_stats\",\"arguments\":{}}"),
                obs(1, "ledger_stats", "{\"error\":\"参数 projectId 必须是纯数字\"}")));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer).isEqualTo("工具调用未成功：参数 projectId 必须是纯数字。请检查输入后重试。");
    }

    @Test
    void invalidJsonObservationIsTreatedAsToolError() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("灭火器压力表超压怎么办"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", "{\"aiStatus\":\"GENERATED_DRAFT\",\"items\":[{\"clauseId\":\"5\"")));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer).contains("工具调用未成功：").contains("请检查输入后重试");
    }

    @Test
    void multipleObservationTypesAreCombinedInFixedOrder() {
        List<ChatTurn> messages = new ArrayList<>();
        messages.add(system());
        messages.add(question("解读 SYN-LXFD-04-001 的评分规则和台账统计"));
        messages.add(assistant(KB_SEARCH_DECISION));
        messages.add(obs(1, "kb_search", kbDraftObservation()));
        messages.add(assistant(INTERPRET_DECISION));
        messages.add(obs(2, "clause_interpret", interpretObservation()));
        messages.add(assistant("{\"thought\":\"查询规则\",\"action\":\"tool_call\",\"tool\":\"rule_lookup\",\"arguments\":{\"clauseId\":\"5\"}}"));
        messages.add(obs(3, "rule_lookup", ruleLookupObservation()));
        messages.add(assistant("{\"thought\":\"查询台账\",\"action\":\"tool_call\",\"tool\":\"ledger_stats\",\"arguments\":{}}"));
        messages.add(obs(4, "ledger_stats", ledgerStatsObservation()));

        String answer = assertFinal(decideNode(command(messages)));

        int kbIdx = answer.indexOf("根据已发布标准检索结果");
        int interpretIdx = answer.indexOf("条款解读：适用范围——");
        int ruleIdx = answer.indexOf("该条款关联的已发布评分规则");
        int ledgerIdx = answer.indexOf("当前台账统计");
        assertThat(kbIdx).isGreaterThanOrEqualTo(0);
        assertThat(interpretIdx).isGreaterThan(kbIdx);
        assertThat(ruleIdx).isGreaterThan(interpretIdx);
        assertThat(ledgerIdx).isGreaterThan(ruleIdx);
        assertThat(answer).contains("扣分合计 12.5 分");
    }

    @Test
    void longFinalAnswerIsTruncatedTo400Chars() {
        String longText = "很长的要求点说明".repeat(80);
        String interpret = "{\"aiStatus\":\"GENERATED_DRAFT\",\"applicableScope\":\"" + longText + "\","
                + "\"requirementPoints\":[{\"text\":\"" + longText + "\"}],\"checklist\":[{\"type\":\"SITE\"}]}";
        AgentChatCommand cmd = command(List.of(
                system(),
                question("解读 SYN-LXFD-04-001 的要求"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation()),
                assistant(INTERPRET_DECISION),
                obs(2, "clause_interpret", interpret)));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer).hasSize(400);
    }

    // ------------------------------------------------------------------ forceFinal / 多步分支

    @Test
    void forceFinalMessageWithoutMultiStepProducesFinalFromObservations() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("风机机舱灭火器压力表超压怎么办"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation()),
                forceFinalMessage(1)));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer)
                .contains("SYN-LXFD-04-001《风机机舱灭火器配置与检查》")
                .contains("需评估员人工复核");
    }

    @Test
    void forceFinalWithMultiStepQuestionStillCallsKbSearchForMaxStepsTest() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("多步测试：请连续搜索"),
                assistant(KB_SEARCH_DECISION),
                obs(1, "kb_search", kbDraftObservation()),
                forceFinalMessage(1)));

        JsonNode root = decideNode(cmd);

        assertToolCall(root, "kb_search");
        assertThat(root.path("arguments").path("query").asString()).contains("多步测试");
    }

    @Test
    void forceFinalWithoutObservationsReturnsSafeFinal() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("任意问题"),
                forceFinalMessage(1)));

        String answer = assertFinal(decideNode(cmd));

        assertThat(answer).contains("暂未获得可用的工具观察结果");
    }

    // ------------------------------------------------------------------ 其它口径

    @Test
    void decisionIsDeterministicAndArgumentsUseExactKeys() {
        AgentChatCommand cmd = command(List.of(
                system(),
                question("现在台账扣分合计是多少？"),
                assistant("{\"thought\":\"查询台账\",\"action\":\"tool_call\",\"tool\":\"ledger_stats\",\"arguments\":{}}"),
                obs(1, "ledger_stats", ledgerStatsObservation())));

        String first = StubAgentChatPolicy.decide(cmd);
        String second = StubAgentChatPolicy.decide(cmd);

        assertThat(first).isEqualTo(second);
        JsonNode root = MAPPER.readTree(first);
        assertThat(root.path("action").asString()).isEqualTo("final");
        assertThat(root.path("tool").isMissingNode()).isTrue();
        assertThat(root.path("arguments").isMissingNode()).isTrue();
    }

    @Test
    void projectSuffixInUserQuestionIsNotPartOfQuestionText() {
        // agent 模块在“用户问题：”末尾追加当前项目 ID 提示，不应影响关键词判定与 query 长度
        AgentChatCommand cmd = command(List.of(
                system(),
                user("用户问题：现在台账统计如何（当前项目 ID：5，可传给支持 projectId 的工具）")));

        JsonNode root = decideNode(cmd);

        assertToolCall(root, "ledger_stats");
        // 问题里只有“当前项目 ID”，没有“项目ID”写法 → 不解析 projectId（按 spec 只解析“项目ID”）
        assertThat(root.path("arguments").isEmpty()).isTrue();
    }

    @Test
    void stubProviderReturnsStubModelAndParseableContent() {
        AiProperties props = new AiProperties("STUB", "", "", "", "",
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0L, 0, true, null, null);
        StubAiProvider provider = new StubAiProvider(props);

        AgentChatResult result = provider.agentChat(firstTurn("现在台账扣分合计是多少？"));

        assertThat(result.succeeded()).isTrue();
        assertThat(result.modelId()).isEqualTo("stub-chat-v0");
        assertThat(result.degradeReason()).isNull();
        assertThat(result.aiCallId()).isNull();
        assertThat(result.promptTokens()).isPositive();
        assertThat(result.completionTokens()).isPositive();
        JsonNode root = MAPPER.readTree(result.content());
        assertThat(root.path("action").asString()).isEqualTo("tool_call");
        assertThat(root.path("tool").asString()).isEqualTo("ledger_stats");
    }
}
