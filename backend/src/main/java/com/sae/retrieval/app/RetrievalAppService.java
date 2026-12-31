package com.sae.retrieval.app;

import com.sae.ai.api.AiAnchor;
import com.sae.ai.api.AiCitation;
import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiEnvelope;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.AiPurpose;
import com.sae.ai.api.AiStatus;
import com.sae.ai.api.AiSuggestedAction;
import com.sae.ai.api.AiUnavailableException;
import com.sae.ai.api.AiWarning;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankItem;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F1Source;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.kb.api.ChunkHit;
import com.sae.kb.api.KbAnchor;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.kb.api.ScopeStats;
import com.sae.kb.api.SearchFilter;
import com.sae.project.api.ProfileReadPort;
import com.sae.project.api.ProfileReadPort.ProfileSnapshot;
import com.sae.retrieval.api.dto.LinkedRuleDto;
import com.sae.retrieval.api.dto.RawScore;
import com.sae.retrieval.api.dto.ScoreBreakdown;
import com.sae.retrieval.api.dto.SearchItem;
import com.sae.retrieval.api.dto.SearchRequest;
import com.sae.retrieval.api.dto.SearchResponse;
import com.sae.retrieval.api.dto.TimingDto;
import com.sae.retrieval.domain.EvidenceJudge;
import com.sae.retrieval.domain.Glossary;
import com.sae.retrieval.domain.InjectionScanner;
import com.sae.retrieval.domain.QueryNormalizer;
import com.sae.retrieval.domain.RrfFusion;
import com.sae.retrieval.infra.RetrievalLogRepository;
import com.sae.retrieval.infra.RetrievalLogRepository.RetrievalLogRow;
import com.sae.retrieval.infra.RetrievalProperties;
import com.sae.rule.api.RuleQueryPort;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 检索与 F1 问题匹配编排（核心用例，契约 §3.4）：
 *
 * <ol>
 *   <li>取当前用户 → 严格解析入参（SAE-RET-1001 + fieldErrors）→ 组装 {@link SearchFilter}；</li>
 *   <li>projectId 非空时读企业档案（不存在 404 SAE-RET-2001），拼 profileSummary；</li>
 *   <li>查询归一化（术语扩展 + bigram）；</li>
 *   <li>关键词通道（{@link KbRetrievalPort#keywordCandidates}）；异常只降级为空列表；</li>
 *   <li>向量通道（{@link AiGateway#embed} → {@link KbRetrievalPort#vectorNeighbors}）；不可用 → embeddingFailed + DEGRADED；</li>
 *   <li>RRF 融合（{@link RrfFusion}）→ 按条款聚合代表 chunk / 两路最小名次 / 最大 cosine / 命中词 / clauseEvidence；</li>
 *   <li>排序：条款 RRF 降序 → clauseEvidence 降序 → clauseId 升序；</li>
 *   <li>证据阈值判定（{@link EvidenceJudge}，用全部候选条款）；未过 → 拒答（不调重排，写 recordSkipped 作为 aiCallId）；</li>
 *   <li>重排（{@link AiGateway#rerankF1}，前 candidateLimit 条）：成功 → 按 STRONG/WEAK/NONE 重排、丢 NONE、RERANK_NONE /
 *       RERANK_WEAK_LOW 拒答、否则 GENERATED_DRAFT；失败 → NOT_GENERATED（候选仍返回，按 RRF/证据顺序）+ DEGRADED + RETRY；</li>
 *   <li>拒答分支：items=[]、insufficientReason、degraded=true/INSUFFICIENT_EVIDENCE、warnings + suggestedActions；</li>
 *   <li>收尾：degraded/degradeReason、warnings 去重（按 code 保留首条）、suggestedActions；</li>
 *   <li>citations 与 items 对齐（quote 为条款原文，不截断；statusAtCitation = currentStatus = effectStatus）；</li>
 *   <li>分数（4 位小数）与分阶段耗时；</li>
 *   <li>写 retrieval_log（失败不阻断响应）→ 组装响应；rawScores 仅 /test 返回；</li>
 *   <li>返回。除入参校验/项目 404 的 ApiException 外，内部异常一律就地降级，不返回 500。</li>
 * </ol>
 *
 * <p>事务：本方法**不加 @Transactional**——重排可能调外部模型耗时较长，不应持有数据库连接；retrieval_log 由
 * repository 单条 INSERT 自动提交；ai_call_log 由 ai 模块独立写入。</p>
 */
@Service
public class RetrievalAppService {

    private static final Logger log = LoggerFactory.getLogger(RetrievalAppService.class);
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    /** 重排提示词版本（兜底；实际取重排结果里的 promptVersion）。 */
    static final String PROMPT_VERSION = "f1-match@v1";
    static final String PROMPT_KEY = "f1-match";
    /** F1Source.excerpt 截断长度。 */
    static final int EXCERPT_MAX = 600;
    /** profileSummary 截断长度。 */
    static final int PROFILE_SUMMARY_MAX = 120;
    /** recordSkipped 的 requestExcerpt 截断长度。 */
    static final int SKIPPED_EXCERPT_MAX = 500;

    static final String MSG_INJECTION = "输入或输出包含疑似指令注入内容，已按数据处理";
    static final String MSG_CUSTOM_UNVERIFIED = "结果包含未官方核验的自定义标准，仅供参考";
    static final String MSG_REFUSAL_DEGRADED = "未在已发布标准库中找到足够可靠的依据";
    static final String MSG_EMBEDDING_DEGRADED = "向量通道不可用，本次仅按关键词召回";
    static final String MSG_LOW_CONFIDENCE = "匹配置信度较低，请人工核对依据";

    private final AiGateway aiGateway;
    private final KbRetrievalPort kbPort;
    private final RuleQueryPort ruleQueryPort;
    private final ProfileReadPort profileReadPort;
    private final CurrentUserProvider currentUserProvider;
    private final RetrievalLogRepository retrievalLogRepository;
    private final RetrievalProperties properties;
    private final Glossary glossary;

    public RetrievalAppService(AiGateway aiGateway, KbRetrievalPort kbPort, RuleQueryPort ruleQueryPort,
                               ProfileReadPort profileReadPort, CurrentUserProvider currentUserProvider,
                               RetrievalLogRepository retrievalLogRepository, RetrievalProperties properties,
                               Glossary glossary) {
        this.aiGateway = aiGateway;
        this.kbPort = kbPort;
        this.ruleQueryPort = ruleQueryPort;
        this.profileReadPort = profileReadPort;
        this.currentUserProvider = currentUserProvider;
        this.retrievalLogRepository = retrievalLogRepository;
        this.properties = properties;
        this.glossary = glossary;
    }

    /** POST /api/retrieval/search：不返回 rawScores（rawScores=null）。 */
    public SearchResponse search(Map<String, Object> body) {
        return execute(body, false);
    }

    /** POST /api/retrieval/test（仅 ADMIN）：返回 rawScores（前 candidateLimit 条候选的原始分数）。 */
    public SearchResponse testSearch(Map<String, Object> body) {
        return execute(body, true);
    }

    // ================================================================== 核心编排

    private SearchResponse execute(Map<String, Object> body, boolean includeRawScores) {
        long t0 = System.nanoTime();
        CurrentUser actor = currentUserProvider.requireCurrent();
        Long actorId = parseUserId(actor);
        SearchRequest req = SearchRequestParser.parse(body, properties);
        SearchFilter filter = new SearchFilter(req.libraryIds(), req.industry(), req.domain(), req.mandatoryOnly(),
                req.includeHistory(), req.includeCustomUnverified());

        // ② 项目档案（可选）：仅作上下文与行业推断，不硬过滤
        String profileSummary = "";
        Long enterpriseProfileId = null;
        if (req.projectId() != null) {
            ProfileSnapshot snapshot = profileReadPort.findByProjectId(req.projectId())
                    .orElseThrow(() -> new ApiException(ErrorCode.RET_2001, "项目不存在：" + req.projectId()));
            enterpriseProfileId = snapshot.profileId();
            profileSummary = truncate(buildProfileSummary(snapshot), PROFILE_SUMMARY_MAX);
        }

        // ③ 查询归一化
        long tNormalize = System.nanoTime();
        QueryNormalizer.NormalizedQuery nq = QueryNormalizer.normalize(req.query(), glossary);
        long normalizeMs = elapsedMs(tNormalize);

        // ④ 关键词通道（terms 为空则跳过）
        long tKeyword = System.nanoTime();
        List<ChunkHit> keywordHits = List.of();
        if (!nq.terms().isEmpty()) {
            try {
                keywordHits = nonNull(kbPort.keywordCandidates(nq.terms(), nq.normalized(), filter,
                        properties.keywordTopN()));
            } catch (RuntimeException ex) {
                log.warn("关键词通道查询失败，本次按空结果继续：{}", ex.getMessage(), ex);
                keywordHits = List.of();
            }
        }
        long keywordMs = elapsedMs(tKeyword);

        // ⑤ 向量通道：embedding 不可用（或任何异常）只降级为“仅关键词”，不抛出
        long tVector = System.nanoTime();
        boolean embeddingFailed = false;
        List<ChunkHit> vectorHits = List.of();
        try {
            EmbedResult embed = aiGateway.embed(new EmbedCommand(List.of(req.query()), AiPurpose.EMBED_QUERY, actorId,
                    "RETRIEVAL_QUERY", null));
            if (embed == null || embed.vectors() == null || embed.vectors().isEmpty()
                    || embed.vectors().get(0) == null || embed.vectors().get(0).length == 0) {
                embeddingFailed = true;
                log.warn("查询向量化未返回有效向量，本次仅按关键词召回");
            } else {
                vectorHits = nonNull(kbPort.vectorNeighbors(aiGateway.embeddingModelId(), embed.vectors().get(0),
                        filter, properties.vectorTopN()));
            }
        } catch (AiUnavailableException ex) {
            embeddingFailed = true;
            log.warn("查询向量化不可用（{}），本次仅按关键词召回：{}", ex.reason(), ex.getMessage());
        } catch (RuntimeException ex) {
            embeddingFailed = true;
            log.warn("向量通道异常，本次仅按关键词召回：{}", ex.getMessage(), ex);
        }
        long vectorMs = elapsedMs(tVector);

        // ⑥ RRF 融合 + 按条款聚合
        List<Long> keywordIds = keywordHits.stream().map(ChunkHit::chunkId).toList();
        List<Long> vectorIds = vectorHits.stream().map(ChunkHit::chunkId).toList();
        List<RrfFusion.Fused> fused = RrfFusion.fuse(keywordIds, vectorIds, properties.rrfK());
        Map<Long, Integer> keywordRankByChunk = ranksByChunk(keywordIds);
        Map<Long, Integer> vectorRankByChunk = ranksByChunk(vectorIds);
        Map<Long, ChunkHit> hitByChunk = new LinkedHashMap<>();
        for (ChunkHit hit : keywordHits) {
            hitByChunk.putIfAbsent(hit.chunkId(), hit);
        }
        for (ChunkHit hit : vectorHits) {
            hitByChunk.merge(hit.chunkId(), hit, RetrievalAppService::mergeHit);
        }

        Map<Long, ClauseCand> byClause = new LinkedHashMap<>();
        for (RrfFusion.Fused f : fused) {
            ChunkHit hit = hitByChunk.get(f.chunkId());
            if (hit == null) {
                continue;
            }
            ClauseCand cand = byClause.get(hit.clauseId());
            if (cand == null) {
                // 融合顺序下该条款首次出现的 chunk 即代表 chunk
                cand = new ClauseCand(hit.clauseId(), hit, f.chunkId(), f.rrf(), f.source());
                byClause.put(hit.clauseId(), cand);
            }
            // 同一条款多个 chunk 时：RRF 取最大值、关键词/向量名次取最小值、cosine 取最大值
            cand.clauseRrf = Math.max(cand.clauseRrf, f.rrf());
            Integer keywordRank = keywordRankByChunk.get(f.chunkId());
            if (keywordRank != null && (cand.keywordRank == null || keywordRank < cand.keywordRank)) {
                cand.keywordRank = keywordRank;
            }
            Integer vectorRank = vectorRankByChunk.get(f.chunkId());
            if (vectorRank != null && (cand.vectorRank == null || vectorRank < cand.vectorRank)) {
                cand.vectorRank = vectorRank;
            }
            if (hit.cosine() != null) {
                cand.cosine = cand.cosine == null ? hit.cosine() : Math.max(cand.cosine, hit.cosine());
            }
        }
        for (ClauseCand cand : byClause.values()) {
            ChunkHit rep = cand.representative;
            String haystack = (nz(rep.clauseText()) + " " + nz(rep.clauseTitle()) + " " + nz(rep.clauseNo()))
                    .toLowerCase(Locale.ROOT);
            List<String> matched = new ArrayList<>();
            for (String term : nq.terms()) {
                if (!matched.contains(term) && haystack.contains(term)) {
                    matched.add(term);
                }
            }
            cand.matchedTerms = List.copyOf(matched);
            // 有效命中数（契约 §3.4 第 6 步补充）：去重命中词数 + 精确命中该条款 clauseNo（忽略大小写）的词数
            // ——查询里出现完整条款号时该词按 2 个命中计（matchedTerms 仍只列一次）
            cand.keywordHits = EvidenceJudge.effectiveHits(cand.matchedTerms, rep.clauseNo());
            // 负 cosine 按 0 计入证据分（与 top1Cosine “缺则 0” 口径一致）；展示仍用真实 cosine
            double cosineForEvidence = Math.max(0.0, cand.cosine == null ? 0.0 : cand.cosine);
            cand.clauseEvidence = EvidenceJudge.round4(EvidenceJudge.clauseEvidence(cosineForEvidence,
                    cand.keywordHits, properties.embeddingWeight(), properties.keywordWeight()));
        }

        // ⑦ 排序：条款 RRF 降序 → clauseEvidence 降序 → clauseId 升序
        List<ClauseCand> sorted = new ArrayList<>(byClause.values());
        sorted.sort(Comparator.comparingDouble((ClauseCand c) -> c.clauseRrf).reversed()
                .thenComparing(Comparator.comparingDouble((ClauseCand c) -> c.clauseEvidence).reversed())
                .thenComparingLong(c -> c.clauseId));

        // ⑧ 证据阈值判定（用全部候选条款，不是截断后）
        List<EvidenceJudge.ClauseCandidate> judgeInput = sorted.stream()
                .map(c -> new EvidenceJudge.ClauseCandidate(c.clauseId,
                        c.cosine == null ? 0.0 : c.cosine, c.keywordHits))
                .toList();
        EvidenceJudge.Judgement judgement = EvidenceJudge.judge(judgeInput, properties.embeddingWeight(),
                properties.keywordWeight(), properties.minEvidenceScore(), properties.top1CosineFloor());

        // ⑨ 重排 / 拒答
        AiStatus aiStatus = null;
        String confidence = null;
        String aiCallId = null;
        String promptVersion = PROMPT_VERSION;
        String modelId = safeChatModelId();
        boolean rerankFailed = false;
        AiDegradeReason rerankDegradeReason = null;
        List<AiWarning> rerankWarnings = List.of();
        List<Selected> selected = new ArrayList<>();
        boolean insufficient = false;
        String insufficientReason = null;
        long rerankMs = 0L;

        if (judgement.insufficient()) {
            // 阈值未过：不调重排模型，写一条 REJECTED_INSUFFICIENT_EVIDENCE 作为 aiCallId（步骤 ⑩ 统一处理）
            insufficient = true;
            insufficientReason = judgement.insufficientReason();
        } else {
            int candidateCount = Math.min(properties.candidateLimit(), sorted.size());
            List<F1Source> sources = new ArrayList<>(candidateCount);
            for (int i = 0; i < candidateCount; i++) {
                ClauseCand c = sorted.get(i);
                sources.add(new F1Source(String.valueOf(c.clauseId), c.representative.clauseNo(),
                        c.representative.standardNo(), c.representative.clauseTitle(),
                        truncate(nz(c.representative.content()), EXCERPT_MAX),
                        c.keywordHits, i + 1, c.matchedTerms));
            }
            long tRerank = System.nanoTime();
            F1RerankResult rr = rerankSafely(new F1RerankCommand(req.query(), sources, profileSummary, null, actorId,
                    "RETRIEVAL", null));
            rerankMs = elapsedMs(tRerank);
            aiCallId = rr.aiCallId();
            if (rr.promptVersion() != null && !rr.promptVersion().isBlank()) {
                promptVersion = rr.promptVersion();
            }
            if (rr.modelId() != null && !rr.modelId().isBlank()) {
                modelId = rr.modelId();
            }
            rerankWarnings = rr.warnings() == null ? List.of() : rr.warnings();

            if (rr.succeeded()) {
                Map<String, F1RerankItem> itemByClause = new HashMap<>();
                if (rr.items() != null) {
                    for (F1RerankItem item : rr.items()) {
                        if (item != null && item.clauseId() != null) {
                            itemByClause.putIfAbsent(item.clauseId(), item);
                        }
                    }
                }
                // 按 severity（STRONG 0 / WEAK 1 / NONE 2）→ 原候选顺序重排，丢掉 NONE
                List<Selected> ranked = new ArrayList<>();
                for (int i = 0; i < candidateCount; i++) {
                    ClauseCand c = sorted.get(i);
                    F1RerankItem item = itemByClause.get(String.valueOf(c.clauseId));
                    if (item == null) {
                        continue;
                    }
                    int severity = severity(item.relevance());
                    if (severity >= 2) {
                        continue;
                    }
                    ranked.add(new Selected(c, item, severity, i));
                }
                ranked.sort(Comparator.comparingInt((Selected s) -> s.severity).thenComparingInt(s -> s.order));
                if (ranked.isEmpty()) {
                    insufficient = true;
                    insufficientReason = EvidenceJudge.RERANK_NONE;
                } else {
                    String topRelevance = upper(nz(ranked.get(0).item.relevance()));
                    boolean anyStrong = ranked.stream().anyMatch(s -> "STRONG".equals(upper(nz(s.item.relevance()))));
                    String overall = rr.confidence() != null && !rr.confidence().isBlank()
                            ? upper(rr.confidence()) : (anyStrong ? "MEDIUM" : "LOW");
                    if ("WEAK".equals(topRelevance) && "LOW".equals(overall)) {
                        insufficient = true;
                        insufficientReason = EvidenceJudge.RERANK_WEAK_LOW;
                    } else {
                        aiStatus = AiStatus.GENERATED_DRAFT;
                        confidence = overall;
                        int topK = Math.min(req.topK(), ranked.size());
                        for (int i = 0; i < topK; i++) {
                            selected.add(ranked.get(i));
                        }
                    }
                }
            } else {
                // 重排失败：候选照常返回（按 RRF/证据顺序），不生成 AI 说明
                rerankFailed = true;
                rerankDegradeReason = rr.degradeReason();
                int topK = Math.min(req.topK(), sorted.size());
                for (int i = 0; i < topK; i++) {
                    selected.add(new Selected(sorted.get(i), null, 0, i));
                }
            }
        }

        // ⑩ 拒答分支
        if (insufficient) {
            aiStatus = AiStatus.INSUFFICIENT_EVIDENCE;
            selected.clear();
            if (aiCallId == null || aiCallId.isBlank()) {
                aiCallId = recordSkippedSafely(actorId, req.query(), insufficientReason);
            }
        } else if (aiStatus == null) {
            aiStatus = AiStatus.NOT_GENERATED;
        }

        // ⑪ degraded / degradeReason / warnings / suggestedActions
        boolean degraded;
        String degradeReason;
        if (insufficient) {
            degraded = true;
            degradeReason = AiDegradeReason.INSUFFICIENT_EVIDENCE.name();
        } else if (rerankFailed) {
            degraded = true;
            degradeReason = (rerankDegradeReason == null ? AiDegradeReason.AI_NOT_CONFIGURED : rerankDegradeReason).name();
        } else if (embeddingFailed) {
            degraded = true;
            degradeReason = AiDegradeReason.EMBEDDING_UNAVAILABLE.name();
        } else {
            degraded = false;
            degradeReason = null;
        }

        Map<String, AiWarning> warningMap = new LinkedHashMap<>();
        if (InjectionScanner.suspicious(req.query())) {
            warningMap.putIfAbsent("INJECTION_SUSPECTED", new AiWarning("INJECTION_SUSPECTED", MSG_INJECTION));
        }
        for (AiWarning warning : rerankWarnings) {
            if (warning != null && warning.code() != null && !warning.code().isBlank()) {
                warningMap.putIfAbsent(warning.code(), new AiWarning(warning.code(),
                        warning.message() == null || warning.message().isBlank()
                                ? defaultWarningMessage(warning.code()) : warning.message()));
            }
        }
        if (!insufficient && selected.stream().anyMatch(s -> s.candidate.representative.isCustomUnverified())) {
            warningMap.putIfAbsent("CUSTOM_UNVERIFIED", new AiWarning("CUSTOM_UNVERIFIED", MSG_CUSTOM_UNVERIFIED));
        }
        if (insufficient) {
            warningMap.putIfAbsent("DEGRADED", new AiWarning("DEGRADED", MSG_REFUSAL_DEGRADED));
        } else if (rerankFailed) {
            warningMap.putIfAbsent("DEGRADED", new AiWarning("DEGRADED",
                    "AI 说明暂不可用（" + degradeReason + "），候选已按关键词/语义相关度排序"));
        } else if (embeddingFailed) {
            warningMap.putIfAbsent("DEGRADED", new AiWarning("DEGRADED", MSG_EMBEDDING_DEGRADED));
        }
        if (aiStatus == AiStatus.GENERATED_DRAFT && ("LOW".equals(confidence)
                || selected.stream().anyMatch(s -> "WEAK".equals(upper(nz(s.item.relevance())))))) {
            warningMap.putIfAbsent("LOW_CONFIDENCE", new AiWarning("LOW_CONFIDENCE", MSG_LOW_CONFIDENCE));
        }
        List<AiWarning> warnings = List.copyOf(warningMap.values());

        List<AiSuggestedAction> suggestedActions = new ArrayList<>();
        if (insufficient) {
            suggestedActions.add(AiSuggestedAction.of("ADD_KEYWORDS", "补充关键词后重试"));
            suggestedActions.add(AiSuggestedAction.of("MANUAL_PICK_CLAUSE", "手动选择条款范围"));
            suggestedActions.add(AiSuggestedAction.of("UPLOAD_STANDARD", "上传并发布标准"));
            if (!req.includeHistory()) {
                suggestedActions.add(AiSuggestedAction.of("ENABLE_HISTORY", "包含已废止的历史版本重试"));
            }
            if (embeddingFailed || rerankFailed) {
                suggestedActions.add(AiSuggestedAction.of("RETRY", "重试获取 AI 说明"));
            }
        } else if (rerankFailed) {
            suggestedActions.add(AiSuggestedAction.of("RETRY", "重试获取 AI 说明"));
        }

        // ⑫ items + citations（quote 为条款原文，不截断；citation 与 items 一一对齐）
        List<Long> finalClauseIds = selected.stream().map(s -> s.candidate.clauseId).toList();
        Map<Long, List<LinkedRuleDto>> linkedRulesByClause = loadLinkedRules(finalClauseIds);
        List<SearchItem> items = new ArrayList<>(selected.size());
        List<AiCitation> citations = new ArrayList<>(selected.size());
        for (Selected s : selected) {
            ClauseCand c = s.candidate;
            ChunkHit rep = c.representative;
            String quote = nz(rep.content());
            List<KbAnchor> anchors = rep.anchors() == null ? List.of() : rep.anchors();
            double rrfRounded = EvidenceJudge.round4(c.representativeRrf);
            items.add(new SearchItem(
                    String.valueOf(c.clauseId),
                    String.valueOf(rep.standardVersionId()),
                    String.valueOf(rep.documentId()),
                    rep.standardNo(),
                    rep.standardName(),
                    rep.versionLabel(),
                    rep.clauseNo(),
                    rep.clauseTitle(),
                    rep.clauseLevel(),
                    rep.mandatory(),
                    rep.effectStatus(),
                    rep.isCustomUnverified(),
                    rep.industryCode(),
                    rep.domainTags() == null ? List.of() : rep.domainTags(),
                    anchors,
                    quote,
                    String.valueOf(c.chunkId),
                    rrfRounded,
                    new ScoreBreakdown(rrfRounded, c.keywordRank, c.vectorRank, c.keywordHits,
                            c.matchedTerms, c.cosine == null ? null : EvidenceJudge.round4(c.cosine),
                            c.clauseEvidence),
                    c.source,
                    s.item == null ? null : upper(s.item.relevance()),
                    s.item == null ? null : upper(s.item.confidence()),
                    s.item == null ? null : s.item.reason(),
                    linkedRulesByClause.getOrDefault(c.clauseId, List.of())));
            citations.add(new AiCitation(
                    String.valueOf(c.clauseId),
                    String.valueOf(rep.standardVersionId()),
                    rep.versionLabel(),
                    rep.standardNo(),
                    rep.clauseNo(),
                    quote,
                    toAiAnchors(anchors),
                    rep.effectStatus(),
                    rep.effectStatus()));
        }

        // ⑬ 分数与耗时
        double topScore = judgement.evidenceScore();
        double threshold = properties.minEvidenceScore();
        ScopeStats scope = scopeStatsSafely(filter, safeEmbeddingModelId());

        // rawScores：仅 /test 返回，取排序后的前 candidateLimit 条候选（按候选顺序）
        List<RawScore> rawScores = null;
        if (includeRawScores) {
            rawScores = new ArrayList<>();
            int limit = Math.min(properties.candidateLimit(), sorted.size());
            for (int i = 0; i < limit; i++) {
                ClauseCand c = sorted.get(i);
                rawScores.add(new RawScore(
                        String.valueOf(c.clauseId),
                        c.representative.clauseNo(),
                        String.valueOf(c.chunkId),
                        EvidenceJudge.round4(c.representativeRrf),
                        c.keywordRank,
                        c.vectorRank,
                        c.cosine == null ? null : EvidenceJudge.round4(c.cosine),
                        c.keywordHits,
                        c.matchedTerms,
                        c.clauseEvidence));
            }
        }

        // ⑭ 写 retrieval_log（失败不阻断响应：retrievalLogId 置 null）
        int tookMs = (int) elapsedMs(t0);
        TimingDto timing = new TimingDto(normalizeMs, keywordMs, vectorMs, rerankMs, tookMs);
        Map<String, Object> filtersJson = new LinkedHashMap<>();
        filtersJson.put("industry", req.industry());
        filtersJson.put("domain", req.domain());
        filtersJson.put("mandatoryOnly", req.mandatoryOnly());
        filtersJson.put("includeHistory", req.includeHistory());
        filtersJson.put("includeCustomUnverified", req.includeCustomUnverified());
        RetrievalLogRow logRow = new RetrievalLogRow(
                req.query(),
                nq.normalized(),
                nq.expandedTerms(),
                req.libraryIds() == null ? List.of() : req.libraryIds(),
                filtersJson,
                enterpriseProfileId,
                req.topK(),
                finalClauseIds,
                judgement.top1Cosine(),
                judgement.keywordHitCount(),
                judgement.evidenceScore(),
                insufficient,
                insufficientReason,
                degraded,
                degradeReason,
                aiStatus.name(),
                aiCallId,
                tookMs,
                actorId);
        String retrievalLogId = null;
        try {
            retrievalLogId = String.valueOf(retrievalLogRepository.insert(logRow));
        } catch (RuntimeException ex) {
            log.error("写入 retrieval_log 失败（本次检索响应仍正常返回）：{}", ex.getMessage(), ex);
        }

        // ⑮ 组装响应
        OffsetDateTime generatedAt = aiStatus == AiStatus.GENERATED_DRAFT
                ? OffsetDateTime.now(DISPLAY_OFFSET) : null;
        AiEnvelope envelope = AiEnvelope.of(aiStatus, aiCallId, AiPurpose.F1_MATCH.name(), promptVersion, modelId,
                confidence, citations, warnings, suggestedActions, degraded, degradeReason, generatedAt);
        return new SearchResponse(
                req.query(),
                envelope,
                items,
                topScore,
                threshold,
                insufficient,
                insufficientReason,
                judgement.top1Cosine(),
                judgement.keywordHitCount(),
                judgement.evidenceScore(),
                scope,
                nq.expandedTerms(),
                retrievalLogId,
                degraded,
                degradeReason,
                tookMs,
                timing,
                rawScores);
    }

    // ================================================================== 内部类型与工具

    /** 候选条款聚合（跨 chunk）。 */
    private static final class ClauseCand {
        final long clauseId;
        final ChunkHit representative;
        final long chunkId;
        /** 代表 chunk 的 RRF 融合分（用于 SearchItem.score / scoreBreakdown.rrf）。 */
        final double representativeRrf;
        /** 代表 chunk 的来源（BOTH/KEYWORD/VECTOR）。 */
        final String source;
        /** 该条款所有命中 chunk 的最大 RRF（用于候选排序）。 */
        double clauseRrf;
        Integer keywordRank;
        Integer vectorRank;
        Double cosine;
        List<String> matchedTerms = List.of();
        /** 有效命中数：去重命中词数 + 精确命中 clauseNo 的 +1（见 EvidenceJudge#effectiveHits）。 */
        int keywordHits;
        double clauseEvidence;

        ClauseCand(long clauseId, ChunkHit representative, long chunkId, double representativeRrf, String source) {
            this.clauseId = clauseId;
            this.representative = representative;
            this.chunkId = chunkId;
            this.representativeRrf = representativeRrf;
            this.source = source;
            this.clauseRrf = representativeRrf;
        }
    }

    /** 进入最终 items 的候选 + 可选的重排结论（null 表示未生成 AI 说明）。 */
    private record Selected(ClauseCand candidate, F1RerankItem item, int severity, int order) {
    }

    /** 同一 chunk 两路各有一条时合并：补齐 cosine / keywordScore，其余字段相同。 */
    private static ChunkHit mergeHit(ChunkHit a, ChunkHit b) {
        Double cosine = a.cosine() != null ? a.cosine() : b.cosine();
        Double keywordScore = a.keywordScore() != null ? a.keywordScore() : b.keywordScore();
        return new ChunkHit(a.chunkId(), a.clauseId(), a.standardVersionId(), a.documentId(), a.standardNo(),
                a.standardName(), a.versionLabel(), a.clauseNo(), a.clauseTitle(), a.clauseLevel(), a.mandatory(),
                a.industryCode(), a.domainTags(), a.content(), a.clauseText(), a.anchors(), a.effectStatus(),
                a.isCustomUnverified(), cosine, keywordScore);
    }

    /** chunkId → 1 基名次（首次出现为准）。 */
    private static Map<Long, Integer> ranksByChunk(List<Long> chunkIds) {
        Map<Long, Integer> ranks = new LinkedHashMap<>();
        int rank = 0;
        for (Long chunkId : chunkIds) {
            rank++;
            if (chunkId != null) {
                ranks.putIfAbsent(chunkId, rank);
            }
        }
        return ranks;
    }

    /**
     * 安全调用重排：契约上 rerankF1 不抛异常；若实现意外抛异常或返回 null，按模型暂不可用（CIRCUIT_OPEN）降级，
     * 不向调用方抛出（避免 500）。
     */
    private F1RerankResult rerankSafely(F1RerankCommand command) {
        try {
            F1RerankResult result = aiGateway.rerankF1(command);
            if (result != null) {
                return result;
            }
            log.error("F1 重排返回空结果，按模型暂不可用降级");
        } catch (RuntimeException ex) {
            log.error("F1 重排调用异常，按模型暂不可用降级：{}", ex.getMessage(), ex);
        }
        return new F1RerankResult(false, null, PROMPT_KEY, PROMPT_VERSION, safeChatModelId(), List.of(), "LOW",
                List.of(), AiDegradeReason.CIRCUIT_OPEN, 0, 0, 0L, false);
    }

    /** 记录“未调模型但需留痕”的拒答（recordSkipped）；失败只告警，aiCallId 置 null。 */
    private String recordSkippedSafely(Long actorId, String query, String reason) {
        try {
            return aiGateway.recordSkipped(AiPurpose.F1_MATCH, actorId, truncate(query, SKIPPED_EXCERPT_MAX), reason);
        } catch (RuntimeException ex) {
            log.warn("记录拒答调用失败（aiCallId 置空）：{}", ex.getMessage(), ex);
            return null;
        }
    }

    private ScopeStats scopeStatsSafely(SearchFilter filter, String modelId) {
        try {
            ScopeStats stats = kbPort.scopeStats(filter, modelId);
            return stats == null ? new ScopeStats(0, 0, 0, 0, 0) : stats;
        } catch (RuntimeException ex) {
            log.warn("统计检索范围失败（按 0 返回）：{}", ex.getMessage(), ex);
            return new ScopeStats(0, 0, 0, 0, 0);
        }
    }

    /** 关联规则：按最终 item 的条款逐个查询（RuleQueryPort.LinkedRule 不带 clauseId，只能按条款查），失败忽略。 */
    private Map<Long, List<LinkedRuleDto>> loadLinkedRules(List<Long> clauseIds) {
        Map<Long, List<LinkedRuleDto>> result = new LinkedHashMap<>();
        if (clauseIds == null || clauseIds.isEmpty()) {
            return result;
        }
        for (Long clauseId : new LinkedHashSet<>(clauseIds)) {
            try {
                List<LinkedRuleDto> dtos = ruleQueryPort.findLinkedRules(List.of(clauseId)).stream()
                        .map(r -> new LinkedRuleDto(String.valueOf(r.ruleId()), r.ruleCode(), r.ruleVersion(),
                                r.title(), r.level(), r.summary()))
                        .toList();
                result.put(clauseId, dtos);
            } catch (RuntimeException ex) {
                log.warn("查询条款 {} 的关联规则失败（忽略）：{}", clauseId, ex.getMessage());
                result.put(clauseId, List.of());
            }
        }
        return result;
    }

    private String safeChatModelId() {
        try {
            return nz(aiGateway.chatModelId());
        } catch (RuntimeException ex) {
            log.warn("读取 chatModelId 失败：{}", ex.getMessage());
            return "";
        }
    }

    private String safeEmbeddingModelId() {
        try {
            return nz(aiGateway.embeddingModelId());
        } catch (RuntimeException ex) {
            log.warn("读取 embeddingModelId 失败：{}", ex.getMessage());
            return "";
        }
    }

    private static String buildProfileSummary(ProfileSnapshot snapshot) {
        String equipments = snapshot.equipments() == null ? "" : String.join("、", snapshot.equipments());
        return "企业/场站：" + nz(snapshot.companyName()) + "；行业：" + nz(snapshot.industry()) + "；设备：" + equipments;
    }

    private static List<AiAnchor> toAiAnchors(List<KbAnchor> anchors) {
        if (anchors == null || anchors.isEmpty()) {
            return List.of();
        }
        List<AiAnchor> result = new ArrayList<>(anchors.size());
        for (KbAnchor anchor : anchors) {
            if (anchor != null) {
                result.add(new AiAnchor(anchor.page(), anchor.charStart(), anchor.charEnd(), anchor.clauseNoPath(),
                        anchor.fileId()));
            }
        }
        return List.copyOf(result);
    }

    /** 重排 relevance → severity：STRONG 0、WEAK 1、其它（NONE/未知/null）2。 */
    private static int severity(String relevance) {
        String value = upper(nz(relevance));
        if ("STRONG".equals(value)) {
            return 0;
        }
        if ("WEAK".equals(value)) {
            return 1;
        }
        return 2;
    }

    private static String defaultWarningMessage(String code) {
        return switch (code) {
            case "INJECTION_SUSPECTED" -> MSG_INJECTION;
            case "CUSTOM_UNVERIFIED" -> MSG_CUSTOM_UNVERIFIED;
            case "DEGRADED" -> MSG_REFUSAL_DEGRADED;
            case "LOW_CONFIDENCE" -> MSG_LOW_CONFIDENCE;
            default -> code;
        };
    }

    private static Long parseUserId(CurrentUser actor) {
        if (actor == null || actor.userId() == null) {
            return null;
        }
        try {
            return Long.valueOf(actor.userId());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }

    private static String upper(String value) {
        return value == null ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
